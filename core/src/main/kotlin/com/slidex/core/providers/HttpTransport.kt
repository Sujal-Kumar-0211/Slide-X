package com.slidex.core.providers

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.net.URI
import kotlin.random.Random

data class HttpRequest(
    val method: String = "POST",
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val body: String? = null,
    val bodyBytes: ByteArray? = null,
    val timeoutMs: Int = 15_000
)

data class HttpResponse(
    val code: Int,
    val body: String,
    val headers: Map<String, String> = emptyMap()
) {
    val isSuccessful: Boolean get() = code in 200..299
}

interface HttpTransport {
    suspend fun execute(request: HttpRequest): HttpResponse
}

object NetworkPolicyHelper {
    fun isPrivateOrLocalHost(url: String): Boolean {
        return try {
            val rawHost = URI(url).host?.lowercase() ?: return false
            val host = rawHost.removePrefix("[").removeSuffix("]")
            if (host == "localhost" || host == "127.0.0.1" || host == "::1" || host == "0:0:0:0:0:0:0:1" || host.endsWith(".local")) {
                return true
            }
            val parts = host.split(".")
            if (parts.size == 4 && parts.all { it.toIntOrNull() in 0..255 }) {
                val a = parts[0].toInt()
                val b = parts[1].toInt()
                return a == 10 ||
                    (a == 172 && b in 16..31) ||
                    (a == 192 && b == 168) ||
                    (a == 100 && b in 64..127) // Tailscale LAN/mesh
            }
            false
        } catch (_: Exception) {
            false
        }
    }

    fun requireSecurePublicTransport(url: String) {
        val scheme = try {
            URI(url).scheme?.lowercase().orEmpty()
        } catch (_: Exception) {
            ""
        }
        require(scheme == "https" || scheme == "http") { "Invalid URL scheme. Use https:// (or http:// for private LAN only)." }
        if (scheme == "http" && !isPrivateOrLocalHost(url)) {
            throw SecurityException("Plain HTTP is only allowed for private LAN / localhost endpoints. Use HTTPS for public APIs.")
        }
    }
}

suspend fun HttpTransport.executeWithRetry(
    request: HttpRequest,
    maxRetries: Int
): HttpResponse {
    NetworkPolicyHelper.requireSecurePublicTransport(request.url)
    val cappedRetries = maxRetries.coerceIn(0, 3)
    var attempt = 0
    var lastError: Exception? = null
    while (attempt <= cappedRetries) {
        try {
            val resp = execute(request)
            if (resp.code in listOf(429, 500, 502, 503, 504) && attempt < cappedRetries) {
                val retryAfterMs = parseRetryAfterMs(resp.headers)
                val baseBackoffMs = (500L shl attempt) + Random.nextLong(80L, 260L)
                val backoffMs = maxOf(retryAfterMs, baseBackoffMs).coerceAtMost(3_200L)
                delay(backoffMs)
                attempt++
                continue
            }
            return resp
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            lastError = e
            if (attempt >= cappedRetries) throw e
            val backoffMs = ((500L shl attempt) + Random.nextLong(80L, 260L)).coerceAtMost(3_200L)
            delay(backoffMs)
            attempt++
        }
    }
    throw lastError ?: RuntimeException("Network request failed")
}

private fun parseRetryAfterMs(headers: Map<String, String>): Long {
    val raw = headers.entries.firstOrNull { it.key.equals("retry-after", ignoreCase = true) }?.value?.trim()
        ?: return 0L
    val seconds = raw.toLongOrNull() ?: return 0L
    return (seconds.coerceIn(0L, 3L)) * 1_000L
}
