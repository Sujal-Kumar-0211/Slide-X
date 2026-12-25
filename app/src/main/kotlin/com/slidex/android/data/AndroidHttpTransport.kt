package com.slidex.android.data

import com.slidex.core.providers.HttpRequest
import com.slidex.core.providers.HttpResponse
import com.slidex.core.providers.HttpTransport
import com.slidex.core.providers.NetworkPolicyHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

/**
 * Lightweight zero-dependency Android HTTP transport using HttpURLConnection.
 * Enforces HTTPS for all public endpoints while permitting local LAN HTTP (e.g. Ollama).
 */
class AndroidHttpTransport : HttpTransport {

    override suspend fun execute(request: HttpRequest): HttpResponse = withContext(Dispatchers.IO) {
        NetworkPolicyHelper.requireSecurePublicTransport(request.url)

        val conn = (URL(request.url).openConnection() as HttpURLConnection)
        try {
            conn.requestMethod = request.method
            conn.connectTimeout = request.timeoutMs.coerceIn(3_000, 30_000)
            conn.readTimeout = request.timeoutMs.coerceIn(3_000, 45_000)
            conn.instanceFollowRedirects = false
            conn.useCaches = false
            conn.setRequestProperty("Accept", "application/json")
            conn.setRequestProperty("Connection", "keep-alive")

            request.headers.forEach { (k, v) ->
                conn.setRequestProperty(k, v)
            }

            if (request.body != null && request.method != "GET") {
                val bytes = request.body!!.toByteArray(Charsets.UTF_8)
                conn.doOutput = true
                conn.setFixedLengthStreamingMode(bytes.size)
                conn.outputStream.use { out ->
                    out.write(bytes)
                    out.flush()
                }
            }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = if (stream != null) {
                BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
            } else {
                ""
            }

            val respHeaders = linkedMapOf<String, String>()
            conn.headerFields?.forEach { (k, values) ->
                if (k != null && !values.isNullOrEmpty()) {
                    respHeaders[k] = values.joinToString(", ")
                }
            }

            HttpResponse(code = code, body = body, headers = respHeaders)
        } finally {
            conn.disconnect()
        }
    }
}
