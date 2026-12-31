package com.slidex.android.data

import com.slidex.core.providers.HttpRequest
import com.slidex.core.providers.HttpResponse
import com.slidex.core.providers.HttpTransport
import com.slidex.core.providers.NetworkPolicyHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.coroutineContext

/**
 * Lightweight zero-dependency Android HTTP transport using HttpURLConnection.
 * Enforces HTTPS for all public endpoints while permitting local LAN HTTP (e.g. Ollama).
 * Supports binary multipart bodies (bodyBytes) and immediate coroutine-cancel socket abort.
 */
class AndroidHttpTransport : HttpTransport {

    override suspend fun execute(request: HttpRequest): HttpResponse = withContext(Dispatchers.IO) {
        NetworkPolicyHelper.requireSecurePublicTransport(request.url)

        val conn = (URL(request.url).openConnection() as HttpURLConnection)
        val finished = AtomicBoolean(false)
        var completedNormally = false
        val cancelHandle = coroutineContext[Job]?.invokeOnCompletion { cause ->
            if (cause != null && !finished.get()) {
                disconnectExecutor.execute {
                    try {
                        conn.disconnect()
                    } catch (_: Exception) {
                    }
                }
            }
        }
        try {
            conn.requestMethod = request.method
            conn.connectTimeout = request.timeoutMs.coerceIn(3_000, 10_000)
            conn.readTimeout = request.timeoutMs.coerceIn(3_000, 20_000)
            conn.instanceFollowRedirects = false
            conn.useCaches = false
            conn.setRequestProperty("Accept", "application/json")
            conn.setRequestProperty("Connection", "keep-alive")

            request.headers.forEach { (k, v) ->
                conn.setRequestProperty(k, v)
            }

            val payloadBytes = request.bodyBytes
                ?: if (request.body != null && request.method != "GET") {
                    request.body!!.toByteArray(Charsets.UTF_8)
                } else {
                    null
                }
            if (payloadBytes != null && request.method != "GET") {
                conn.doOutput = true
                conn.setFixedLengthStreamingMode(payloadBytes.size)
                conn.outputStream.use { out ->
                    out.write(payloadBytes)
                    out.flush()
                }
            }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = if (stream != null) {
                readBoundedUtf8(stream, MAX_RESPONSE_CHARS)
            } else {
                ""
            }

            val respHeaders = linkedMapOf<String, String>()
            conn.headerFields?.forEach { (k, values) ->
                if (k != null && !values.isNullOrEmpty()) {
                    respHeaders[k] = values.joinToString(", ")
                }
            }

            completedNormally = true
            HttpResponse(code = code, body = body, headers = respHeaders)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (coroutineContext[Job]?.isCancelled == true) {
                throw CancellationException("HTTP request cancelled", e)
            }
            throw e
        } finally {
            finished.set(true)
            cancelHandle?.dispose()
            // Preserve warm HTTP/1.1 keep-alive & HTTP/2 socket pooling on normal completion;
            // only tear down the socket on errors or cancellation.
            if (!completedNormally) {
                try {
                    conn.disconnect()
                } catch (_: Exception) {
                }
            }
        }
    }

    /** Pre-warms DNS and TLS/HTTP2 socket pooling for the active provider with zero API cost. */
    suspend fun prewarmHost(baseUrl: String) = withContext(Dispatchers.IO) {
        try {
            val trimmed = baseUrl.trim().trimEnd('/')
            if (trimmed.isEmpty()) return@withContext
            NetworkPolicyHelper.requireSecurePublicTransport(trimmed)
            val rootUri = java.net.URI(trimmed)
            val hostUrl = if (rootUri.scheme != null && rootUri.authority != null) {
                "${rootUri.scheme}://${rootUri.authority}/"
            } else {
                trimmed
            }
            val conn = (URL(hostUrl).openConnection() as HttpURLConnection)
            try {
                conn.requestMethod = "HEAD"
                conn.connectTimeout = 4_000
                conn.readTimeout = 4_000
                conn.instanceFollowRedirects = false
                conn.setRequestProperty("Connection", "keep-alive")
                conn.responseCode
                try {
                    conn.inputStream?.close()
                } catch (_: Exception) {
                    try { conn.errorStream?.close() } catch (_: Exception) {}
                }
            } catch (_: Exception) {
                try { conn.disconnect() } catch (_: Exception) {}
            }
        } catch (_: Exception) {
        }
    }

    private fun readBoundedUtf8(stream: java.io.InputStream, maxChars: Int): String {
        val sb = StringBuilder()
        val buf = CharArray(8192)
        BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { reader ->
            while (sb.length < maxChars) {
                val read = reader.read(buf, 0, minOf(buf.size, maxChars - sb.length))
                if (read <= 0) break
                sb.append(buf, 0, read)
            }
        }
        return sb.toString()
    }

    private companion object {
        const val MAX_RESPONSE_CHARS = 4 * 1024 * 1024
        val disconnectExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "SlideX-HttpCancel").apply { isDaemon = true }
        }
    }
}
