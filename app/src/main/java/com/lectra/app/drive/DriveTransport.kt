package com.lectra.app.drive

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/** One HTTPS request to Google Drive. */
class HttpRequest(
    val method: String,
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val body: ByteArray? = null,
)

class HttpResponse(val status: Int, headers: Map<String, String>, val body: ByteArray) {
    private val lower = headers.mapKeys { it.key.lowercase() }
    fun header(name: String): String? = lower[name.lowercase()]
    val text: String get() = body.toString(Charsets.UTF_8)
}

/**
 * How Drive requests are sent. The app uses [HttpsTransport]; unit tests use
 * a simulated Drive (test sources and debug builds only, never in release).
 */
interface DriveTransport {
    /** Throws [IOException] when the network fails. */
    suspend fun execute(request: HttpRequest, maxResponseBytes: Long = DEFAULT_MAX): HttpResponse

    companion object {
        const val DEFAULT_MAX = 4L * 1024 * 1024
    }
}

/** Real HTTPS to www.googleapis.com only. Nothing is logged. */
object HttpsTransport : DriveTransport {
    override suspend fun execute(request: HttpRequest, maxResponseBytes: Long): HttpResponse = withContext(Dispatchers.IO) {
        require(request.url.startsWith("https://www.googleapis.com/")) { "Only Google Drive over HTTPS" }
        val c = URL(request.url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = request.method
            c.connectTimeout = 20_000
            c.readTimeout = 60_000
            c.useCaches = false
            c.instanceFollowRedirects = false
            request.headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            val body = request.body
            if (body != null) {
                c.doOutput = true
                c.setFixedLengthStreamingMode(body.size)
                c.outputStream.use { it.write(body) }
            }
            val status = c.responseCode
            val stream: InputStream? = if (status >= 400) c.errorStream else runCatching { c.inputStream }.getOrNull()
            val bytes = stream?.use { readBounded(it, maxResponseBytes) } ?: ByteArray(0)
            val headers = c.headerFields.filterKeys { it != null }.mapValues { it.value.firstOrNull().orEmpty() }
            HttpResponse(status, headers, bytes)
        } finally {
            c.disconnect()
        }
    }

    private fun readBounded(input: InputStream, max: Long): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        while (out.size() < max) {
            val n = input.read(buffer, 0, minOf(buffer.size.toLong(), max - out.size()).toInt())
            if (n < 0) break
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }
}
