package dev.signalengine.core.network

import dev.signalengine.core.model.ModelSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

data class DownloadProgress(
    val modelId: String,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val fraction: Float,
    val status: String,
    val localFilePath: String? = null,
    val errorMessage: String? = null,
)

class ModelDownloader(
    private val client: OkHttpClient = ConditionalHttpClient.defaultOkHttpClient(),
) {
    fun downloadModel(
        spec: ModelSpec,
        destinationDir: File,
        bearerToken: String? = null,
    ): Flow<DownloadProgress> = flow {
        destinationDir.mkdirs()
        val targetFile = File(destinationDir, spec.fileName)
        val partFile = File(destinationDir, "${spec.fileName}.part")

        if (targetFile.exists()) {
            val expected = spec.expectedSha256?.trim()?.lowercase()
            if (expected == null || sha256File(targetFile) == expected) {
                val size = targetFile.length()
                emit(
                    DownloadProgress(
                        modelId = spec.id,
                        downloadedBytes = size,
                        totalBytes = size.coerceAtLeast(spec.sizeBytes),
                        fraction = 1f,
                        status = "Completed",
                        localFilePath = targetFile.absolutePath,
                    ),
                )
                return@flow
            } else {
                targetFile.delete()
            }
        }

        val existingBytes = if (partFile.exists()) partFile.length() else 0L
        val requestBuilder = Request.Builder()
            .url(spec.downloadUrl)
            .header("User-Agent", ConditionalHttpClient.USER_AGENT)
        val cleanToken = bearerToken?.trim()
        if (!cleanToken.isNullOrEmpty()) {
            requestBuilder.header("Authorization", "Bearer $cleanToken")
        }
        if (existingBytes > 0L) {
            requestBuilder.header("Range", "bytes=$existingBytes-")
        }

        try {
            currentCoroutineContext().ensureActive()
            val call = client.newCall(requestBuilder.build())
            call.execute().use { response ->
                // If server rejected range (416), reset .part and restart cleanly
                if (response.code == 416) {
                    partFile.delete()
                    emit(
                        DownloadProgress(
                            modelId = spec.id,
                            downloadedBytes = 0L,
                            totalBytes = spec.sizeBytes,
                            fraction = 0f,
                            status = "Failed",
                            errorMessage = "Range request rejected (HTTP 416); cleared partial file",
                        ),
                    )
                    return@flow
                }

                if (!response.isSuccessful) {
                    val friendlyError = when (response.code) {
                        401, 403 ->
                            "HTTP ${response.code}: Gated Hugging Face model — accept the license on huggingface.co/${spec.huggingFaceRepo} and enter your HF token above, or pick an OPEN model."
                        else -> "HTTP ${response.code}: ${response.message}".trim()
                    }
                    emit(
                        DownloadProgress(
                            modelId = spec.id,
                            downloadedBytes = existingBytes,
                            totalBytes = spec.sizeBytes,
                            fraction = computeFraction(existingBytes, spec.sizeBytes),
                            status = "Failed",
                            errorMessage = friendlyError,
                        ),
                    )
                    return@flow
                }

                val isResume = response.code == 206 && existingBytes > 0L
                val startBytes = if (isResume) existingBytes else 0L
                val body = response.body ?: run {
                    emit(
                        DownloadProgress(
                            modelId = spec.id,
                            downloadedBytes = startBytes,
                            totalBytes = spec.sizeBytes,
                            fraction = computeFraction(startBytes, spec.sizeBytes),
                            status = "Failed",
                            errorMessage = "Empty HTTP response body",
                        ),
                    )
                    return@flow
                }
                val contentLength = body.contentLength()
                val totalBytes = parseTotalBytes(
                    contentRangeHeader = response.header("Content-Range"),
                    contentLength = contentLength,
                    startBytes = startBytes,
                    fallbackTotal = spec.sizeBytes,
                )

                emit(
                    DownloadProgress(
                        modelId = spec.id,
                        downloadedBytes = startBytes,
                        totalBytes = totalBytes,
                        fraction = computeFraction(startBytes, totalBytes),
                        status = "Downloading",
                    ),
                )

                var downloaded = startBytes
                var lastEmittedBytes = startBytes
                var lastEmitTimeMs = System.currentTimeMillis()
                val buffer = ByteArray(BUFFER_SIZE)

                body.byteStream().use { input ->
                    FileOutputStream(partFile, isResume).use { output ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            downloaded += read

                            val now = System.currentTimeMillis()
                            if (downloaded - lastEmittedBytes >= EMIT_BYTE_STEP ||
                                now - lastEmitTimeMs >= EMIT_INTERVAL_MS
                            ) {
                                lastEmittedBytes = downloaded
                                lastEmitTimeMs = now
                                emit(
                                    DownloadProgress(
                                        modelId = spec.id,
                                        downloadedBytes = downloaded,
                                        totalBytes = totalBytes.coerceAtLeast(downloaded),
                                        fraction = computeFraction(downloaded, totalBytes),
                                        status = "Downloading",
                                    ),
                                )
                            }
                        }
                        output.flush()
                    }
                }

                val expectedSha = spec.expectedSha256?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
                if (expectedSha != null) {
                    emit(
                        DownloadProgress(
                            modelId = spec.id,
                            downloadedBytes = downloaded,
                            totalBytes = totalBytes.coerceAtLeast(downloaded),
                            fraction = 0.99f,
                            status = "Verifying",
                        ),
                    )
                    currentCoroutineContext().ensureActive()
                    val actualSha = sha256File(partFile)
                    if (actualSha != expectedSha) {
                        partFile.delete()
                        emit(
                            DownloadProgress(
                                modelId = spec.id,
                                downloadedBytes = 0L,
                                totalBytes = totalBytes,
                                fraction = 0f,
                                status = "Failed",
                                errorMessage = "SHA-256 verification failed (expected $expectedSha, got $actualSha)",
                            ),
                        )
                        return@flow
                    }
                }

                moveAtomically(partFile, targetFile)
                val finalSize = targetFile.length()
                emit(
                    DownloadProgress(
                        modelId = spec.id,
                        downloadedBytes = finalSize,
                        totalBytes = finalSize.coerceAtLeast(totalBytes),
                        fraction = 1f,
                        status = "Completed",
                        localFilePath = targetFile.absolutePath,
                    ),
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emit(
                DownloadProgress(
                    modelId = spec.id,
                    downloadedBytes = if (partFile.exists()) partFile.length() else 0L,
                    totalBytes = spec.sizeBytes,
                    fraction = computeFraction(if (partFile.exists()) partFile.length() else 0L, spec.sizeBytes),
                    status = "Failed",
                    errorMessage = e.message ?: "Model download failed",
                ),
            )
        }
    }.flowOn(Dispatchers.IO)

    private fun parseTotalBytes(
        contentRangeHeader: String?,
        contentLength: Long,
        startBytes: Long,
        fallbackTotal: Long,
    ): Long {
        if (!contentRangeHeader.isNullOrBlank()) {
            val slashIdx = contentRangeHeader.lastIndexOf('/')
            if (slashIdx != -1) {
                val totalStr = contentRangeHeader.substring(slashIdx + 1).trim()
                totalStr.toLongOrNull()?.let { if (it > 0L) return it }
            }
        }
        if (contentLength > 0L) return startBytes + contentLength
        return fallbackTotal.coerceAtLeast(startBytes)
    }

    private fun computeFraction(downloaded: Long, total: Long): Float {
        if (total <= 0L) return 0f
        return (downloaded.toDouble() / total.toDouble()).toFloat().coerceIn(0f, 1f)
    }

    private fun sha256File(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(BUFFER_SIZE)
        FileInputStream(file).use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read == -1) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun moveAtomically(source: File, target: File) {
        try {
            Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: Exception) {
            Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
            )
        }
    }

    companion object {
        private const val BUFFER_SIZE = 64 * 1024
        private const val EMIT_BYTE_STEP = 256 * 1024L
        private const val EMIT_INTERVAL_MS = 150L
    }
}
