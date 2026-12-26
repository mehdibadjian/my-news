package dev.signalengine.core.aiedge

import android.content.Context
import android.net.Uri
import dev.signalengine.core.model.DefaultModelCatalog
import dev.signalengine.core.model.HardwareDelegate
import dev.signalengine.core.model.LocalModelState
import dev.signalengine.core.model.ModelSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest

class ModelStorageManager(private val context: Context) {

    val modelsDir: File = File(context.filesDir, "models").apply {
        if (!exists()) mkdirs()
    }

    fun listLocalModels(
        activePrimaryId: String?,
        activeEmbeddingId: String?,
        delegates: Map<String, HardwareDelegate> = emptyMap(),
    ): List<LocalModelState> {
        return DefaultModelCatalog.models.map { spec ->
            val resolvedFile = findModelFile(spec)
            val isDownloaded = resolvedFile != null
            val isActive = spec.id == activePrimaryId || spec.id == activeEmbeddingId
            val preferredDelegate = delegates[spec.id] ?: HardwareDelegate.AUTO
            LocalModelState(
                spec = spec,
                localPath = resolvedFile?.absolutePath,
                isDownloaded = isDownloaded,
                isActive = isActive,
                downloadProgress = if (isDownloaded) 1f else 0f,
                preferredDelegate = preferredDelegate,
            )
        }
    }

    fun resolveLocalModelPath(modelId: String): String? {
        val spec = DefaultModelCatalog.findById(modelId)
        if (spec != null) {
            return findModelFile(spec)?.absolutePath
        }
        val directFile = File(modelsDir, modelId)
        if (directFile.exists() && directFile.isFile && directFile.length() > 0L) {
            return directFile.absolutePath
        }
        val litertFile = File(modelsDir, "$modelId.litertlm")
        return if (litertFile.exists() && litertFile.isFile && litertFile.length() > 0L) {
            litertFile.absolutePath
        } else {
            null
        }
    }

    suspend fun importFromSafUri(
        uri: Uri,
        targetFileName: String,
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val safeName = File(targetFileName).name
                .takeIf { it.isNotBlank() }
                ?: throw IllegalArgumentException("Invalid target file name")

            if (!modelsDir.exists()) {
                modelsDir.mkdirs()
            }

            val destination = File(modelsDir, safeName)
            val tempFile = File(modelsDir, "$safeName.tmp")
            if (tempFile.exists()) {
                tempFile.delete()
            }

            val inputStream = context.contentResolver.openInputStream(uri)
                ?: throw IllegalStateException("Unable to open input stream for URI: $uri")

            inputStream.use { input ->
                FileOutputStream(tempFile).use { output ->
                    val buffer = ByteArray(DEFAULT_COPY_BUFFER_BYTES)
                    var bytesRead: Int
                    while (input.read(buffer).also { bytesRead = it } != -1) {
                        output.write(buffer, 0, bytesRead)
                    }
                    output.fd.sync()
                }
            }

            if (tempFile.length() <= 0L) {
                tempFile.delete()
                throw IllegalStateException("Imported model file is empty")
            }

            if (destination.exists()) {
                destination.delete()
            }
            if (!tempFile.renameTo(destination)) {
                tempFile.copyTo(destination, overwrite = true)
                tempFile.delete()
            }
            destination
        }
    }

    fun deleteModel(spec: ModelSpec): Boolean {
        val file = findModelFile(spec) ?: File(modelsDir, spec.fileName)
        return if (file.exists()) file.delete() else false
    }

    fun computeSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(DEFAULT_COPY_BUFFER_BYTES)
            var bytesRead: Int
            while (input.read(buffer).also { bytesRead = it } != -1) {
                digest.update(buffer, 0, bytesRead)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun findModelFile(spec: ModelSpec): File? {
        val primary = File(modelsDir, spec.fileName)
        if (primary.exists() && primary.isFile && primary.length() > 0L) {
            return primary
        }
        return null
    }

    private companion object {
        const val DEFAULT_COPY_BUFFER_BYTES = 64 * 1024
    }
}
