package com.lectra.app.acquisition

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

/** A download URL is accepted only after Collaborate offered its own download action. */
object RecordingDownloadPolicy {
    fun isAllowedUrl(value: String): Boolean = runCatching {
        val uri = URI(value)
        val host = uri.host?.lowercase() ?: return false
        uri.scheme.equals("https", true) && uri.rawUserInfo == null &&
            (uri.port == -1 || uri.port == 443) &&
            (host == "au.bbcollab.com" || host == "au-lti.bbcollab.com" || host.endsWith(".cloudfront.net"))
    }.getOrDefault(false)
}

/**
 * Plain HttpURLConnection transport (TLS verified by the platform; cleartext
 * is refused by the network security configuration). Every redirect hop is
 * checked against [isAllowed]. No cookie, header or URL is logged. The offered
 * URL already carries the provider's own authorization; Lectra adds none.
 */
class HttpDownloadTransport(
    private val isAllowed: (String) -> Boolean = RecordingDownloadPolicy::isAllowedUrl,
    private val connectTimeoutMs: Int = 20_000,
    private val readTimeoutMs: Int = 30_000,
) : DownloadTransport {
    override suspend fun open(url: String, offset: Long, validator: String?): DownloadResponse = withContext(Dispatchers.IO) {
        var location = url
        repeat(MAX_REDIRECTS + 1) {
            if (!isAllowed(location)) throw AcquisitionException(AcquisitionException.Reason.PROVIDER, "The download moved to an unsupported location.")
            val connection = (URL(location).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                useCaches = false
                setRequestProperty("Accept", "video/mp4,audio/mp4,text/vtt,application/octet-stream;q=0.9,*/*;q=0.1")
                // Identity: the stored length must match the bytes on disk.
                setRequestProperty("Accept-Encoding", "identity")
                if (offset > 0) {
                    setRequestProperty("Range", "bytes=$offset-")
                    validator?.let { setRequestProperty("If-Range", it) }
                }
            }
            val code = try {
                connection.responseCode
            } catch (e: IOException) {
                connection.disconnect()
                throw e
            }
            if (code in 300..399 && code != 304) {
                val next = connection.getHeaderField("Location")
                connection.disconnect()
                if (next.isNullOrBlank()) throw AcquisitionException(AcquisitionException.Reason.PROVIDER, "The provider did not provide the file.")
                location = URI(location).resolve(next).toString()
                return@repeat
            }
            val body = if (code >= 400) (connection.errorStream ?: java.io.ByteArrayInputStream(ByteArray(0))) else connection.inputStream
            return@withContext DownloadResponse(
                code = code,
                contentLength = connection.contentLengthLong.takeIf { it >= 0 },
                range = ContentRange.parse(connection.getHeaderField("Content-Range")),
                validator = connection.getHeaderField("ETag")?.takeIf { it.isNotBlank() && !it.startsWith("W/") }
                    ?: connection.getHeaderField("Last-Modified")?.takeIf { it.isNotBlank() },
                contentType = connection.contentType,
                body = body,
                onClose = { connection.disconnect() },
            )
        }
        throw AcquisitionException(AcquisitionException.Reason.PROVIDER, "Too many download redirects.")
    }

    private companion object {
        const val MAX_REDIRECTS = 4
    }
}
