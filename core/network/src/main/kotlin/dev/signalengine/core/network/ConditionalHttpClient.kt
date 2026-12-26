package dev.signalengine.core.network

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

sealed class HttpFetchResponse {
    data class Success(
        val body: String,
        val etag: String?,
        val lastModified: String?,
        val statusCode: Int,
    ) : HttpFetchResponse()

    data object NotModified : HttpFetchResponse()

    data class Error(
        val statusCode: Int?,
        val message: String,
    ) : HttpFetchResponse()
}

class ConditionalHttpClient(
    val client: OkHttpClient = defaultOkHttpClient(),
) {
    suspend fun get(
        url: String,
        etag: String? = null,
        lastModified: String? = null,
    ): HttpFetchResponse {
        val requestBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "*/*")

        if (!etag.isNullOrBlank()) {
            requestBuilder.header("If-None-Match", etag)
        }
        if (!lastModified.isNullOrBlank()) {
            requestBuilder.header("If-Modified-Since", lastModified)
        }

        return executeRequest(requestBuilder.build())
    }

    suspend fun postJson(
        url: String,
        jsonBody: String,
    ): HttpFetchResponse {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .post(jsonBody.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        return executeRequest(request)
    }

    private suspend fun executeRequest(request: Request): HttpFetchResponse =
        suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation {
                call.cancel()
            }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) {
                        continuation.resume(
                            HttpFetchResponse.Error(
                                statusCode = null,
                                message = e.message ?: "Network request failed",
                            ),
                        )
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { res ->
                        if (!continuation.isActive) return
                        when {
                            res.code == 304 -> continuation.resume(HttpFetchResponse.NotModified)
                            res.isSuccessful -> {
                                val body = try {
                                    res.body?.string().orEmpty()
                                } catch (e: IOException) {
                                    continuation.resume(
                                        HttpFetchResponse.Error(
                                            statusCode = res.code,
                                            message = e.message ?: "Failed reading response body",
                                        ),
                                    )
                                    return
                                }
                                continuation.resume(
                                    HttpFetchResponse.Success(
                                        body = body,
                                        etag = res.header("ETag"),
                                        lastModified = res.header("Last-Modified"),
                                        statusCode = res.code,
                                    ),
                                )
                            }
                            else -> continuation.resume(
                                HttpFetchResponse.Error(
                                    statusCode = res.code,
                                    message = "HTTP ${res.code}: ${res.message}".trim(),
                                ),
                            )
                        }
                    }
                }
            })
        }

    companion object {
        const val USER_AGENT = "SignalEngine/1.0 (+https://github.com/mehdibadjian/my-news)"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun defaultOkHttpClient(): OkHttpClient =
            OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .writeTimeout(15, TimeUnit.SECONDS)
                .followRedirects(true)
                .build()
    }
}
