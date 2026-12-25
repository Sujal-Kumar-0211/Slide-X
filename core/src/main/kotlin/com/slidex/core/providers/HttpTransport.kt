package com.slidex.core.providers

import kotlinx.coroutines.delay
import java.net.URI
import kotlin.random.Random

data class HttpRequest(
    val method: String = "POST",
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val body: String? = null,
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
            val host = URI(url).host?.lowercase() ?: return false
            if (host == "localhost" || host == "127.0.0.1" || host == "::1" || host.endsWith(".local")) {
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
    var attempt = 0
    var lastError: Exception? = null
    while (attempt <= maxRetries.coerceIn(0, 3)) {
        try {
            val resp = execute(request)
            if (resp.code in listOf(429, 500, 502, 503, 504) && attempt < maxRetries) {
                val backoffMs = (250L shl attempt) + Random.nextLong(50L, 180L)
                delay(backoffMs)
                attempt++
                continue
            }
            return resp
        } catch (e: Exception) {
            lastError = e
            if (attempt >= maxRetries) throw e
            val backoffMs = (250L shl attempt) + Random.nextLong(50L, 180L)
            delay(backoffMs)
            attempt++
        }
    }
    throw lastError ?: RuntimeException("Network request failed")
}
