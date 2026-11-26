package com.lectra.app.acquisition

import android.content.Context
import android.net.Uri
import android.os.StatFs
import com.lectra.app.media.MediaException
import com.lectra.app.storage.SharedImports
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.UUID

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

/** Streams the provider-offered MP4 to private job staging. URLs never enter logs or job records. */
object RecordingDownloader {
    private const val MAX_BYTES = 12L * 1024 * 1024 * 1024
    private const val RESERVE_BYTES = 256L * 1024 * 1024

    suspend fun download(context: Context, offeredUrl: String, onProgress: (Long, Long?) -> Unit): Uri =
        withContext(Dispatchers.IO) {
            if (!RecordingDownloadPolicy.isAllowedUrl(offeredUrl)) throw MediaException("Collaborate offered an unsupported download location.")
            val root = SharedImports.dir(context).apply { mkdirs() }
            val folder = File(root, UUID.randomUUID().toString()).apply { mkdirs() }
            val target = File(folder, "recording.mp4")
            var connection: HttpURLConnection? = null
            try {
                var location = offeredUrl
                repeat(4) {
                    if (!RecordingDownloadPolicy.isAllowedUrl(location)) throw MediaException("The download moved to an unsupported location.")
                    connection = (URL(location).openConnection() as HttpURLConnection).apply {
                        instanceFollowRedirects = false
                        connectTimeout = 20_000
                        readTimeout = 30_000
                        setRequestProperty("Accept", "video/mp4,application/octet-stream")
                    }
                    val code = connection.responseCode
                    if (code in 300..399) {
                        val next = connection.getHeaderField("Location") ?: throw MediaException("Collaborate did not provide a download.")
                        location = URI(location).resolve(next).toString()
                        connection.disconnect()
                        connection = null
                    } else {
                        if (code != 200) throw MediaException("Collaborate could not provide the recording (HTTP $code).")
                        val size = connection.contentLengthLong.takeIf { it > 0 }
                        if (size != null && size > MAX_BYTES) throw MediaException("The recording is too large for Lectra.")
                        val free = StatFs(root.absolutePath).availableBytes
                        if (size != null && size + RESERVE_BYTES > free) throw MediaException("Not enough phone storage for the recording.")
                        connection.inputStream.use { input ->
                            target.outputStream().use { output ->
                                RecordingTransfer.copy(input, output, size, minOf(MAX_BYTES, free - RESERVE_BYTES), onProgress)
                                output.fd.sync()
                            }
                        }
                        return@withContext Uri.fromFile(target)
                    }
                }
                throw MediaException("Too many recording download redirects.")
            } catch (t: Throwable) {
                folder.deleteRecursively()
                throw t
            } finally {
                connection?.disconnect()
            }
        }
}
