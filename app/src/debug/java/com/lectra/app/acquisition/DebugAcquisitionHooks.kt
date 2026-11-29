package com.lectra.app.acquisition

import android.content.Context
import android.net.Uri
import com.lectra.app.media.MediaFormatting
import com.lectra.app.media.MediaProbe
import com.lectra.app.model.Availability
import com.lectra.app.model.BlackboardCourse
import com.lectra.app.model.BlackboardRecording
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.net.URI

/**
 * Debug builds only. Two developer tools, switched on over ADB, never in a
 * release build (src/release has a stub):
 *
 * 1. **Simulated Collaborate provider**, active only while
 *    `files/debug_sim_collaborate/source.mp4` exists (a synthetic file pushed
 *    by the developer, never course content). Courses then shows a fictitious
 *    module "Simulated course (test)" with one recording whose download is
 *    allowed; its job downloads `source.mp4` through the real
 *    [ResumableDownloader] from an in-process server with Range support.
 *    Scenario files in the same folder (read on each request):
 *    `rate` (bytes per second, default 3 MB/s), `drop_at` (byte offset where
 *    the connection is cut once), `expire_after` (bytes after which the current
 *    offer expires once: 403 until a new offer), `no_range` (ignore Range once),
 *    `deny` (the provider refuses the download), `signed_out`,
 *    `source.vtt` (captions offered for the recording).
 * 2. **Collaborate offer probe**: `files/debug_probe_collaborate` containing
 *    `<courseId> <recordingId>` makes Lectra run the real off-screen offer
 *    request once and log only its category (Offered / Denied / SignedOut /
 *    NoAnswer), never a URL. Nothing is downloaded by the probe.
 */
object DebugAcquisitionHooks {
    private const val DIR = "debug_sim_collaborate"
    private const val PROBE = "debug_probe_collaborate"

    @Volatile
    private var instance: Simulated? = null

    fun simulated(context: Context): SimulatedCollaborate? {
        val dir = File(context.filesDir, DIR)
        if (!File(dir, "source.mp4").isFile) return null
        return instance ?: synchronized(this) { instance ?: Simulated(dir).also { instance = it } }
    }

    fun takeProbe(context: Context): Pair<String, String>? {
        val file = File(context.filesDir, PROBE)
        if (!file.isFile) return null
        val parts = runCatching { file.readText().trim().split(Regex("\\s+")) }.getOrNull()
        file.delete()
        if (parts == null || parts.size != 2) return null
        val (course, recording) = parts
        if (!course.matches(Regex("_[0-9]+_1")) || !recording.matches(Regex("[a-fA-F0-9]{32}"))) return null
        return course to recording
    }
}

private class Simulated(private val dir: File) : SimulatedCollaborate {
    private val course = BlackboardCourse(id = COURSE_ID, name = "Simulated course (test)")
    private var offers = 0
    private val expired = mutableSetOf<Int>()

    override fun owns(courseId: String): Boolean = courseId == COURSE_ID

    override fun catalog(context: Context): Pair<BlackboardCourse, List<BlackboardRecording>> {
        val source = File(dir, "source.mp4")
        val durationUs = runCatching { MediaProbe.probe(context, Uri.fromFile(source)).durationUs }.getOrDefault(0L)
        val captions = File(dir, "source.vtt").isFile
        return course to listOf(
            BlackboardRecording(
                id = RECORDING_ID,
                courseId = COURSE_ID,
                courseName = course.name,
                title = "Simulated lecture (synthetic test file)",
                date = "Simulated",
                duration = MediaFormatting.duration(durationUs),
                captions = if (captions) Availability.AVAILABLE else Availability.UNAVAILABLE,
                authorizedDownload = Availability.AVAILABLE,
                sourcePath = "/simulated",
            ),
        )
    }

    override fun verifyDownload(file: File) {
        val source = File(dir, if (file.name.endsWith(".vtt")) "source.vtt" else "source.mp4")
        val got = sha256(file)
        val expected = sha256(source)
        val same = file.length() == source.length() && got == expected
        android.util.Log.i(
            "LectraSim",
            "download check: size ${file.length()} / source ${source.length()}, sha256 $got / source $expected → ${if (same) "IDENTICAL" else "DIFFERENT"}",
        )
    }

    private fun sha256(file: File): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 20)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    override fun provider(recordingId: String): RecordingProvider = object : RecordingProvider {
        override val discovery = SourceDiscovery { kind ->
            synchronized(this@Simulated) {
                when {
                    File(dir, "deny").exists() || recordingId != RECORDING_ID -> DiscoveryResult.Denied
                    File(dir, "signed_out").exists() -> DiscoveryResult.SignedOut
                    kind == OfferKind.CAPTIONS && !File(dir, "source.vtt").isFile -> DiscoveryResult.Denied
                    else -> DiscoveryResult.Found(
                        AuthorizedSource("https://$HOST/${kind.name.lowercase()}/$RECORDING_ID/${++offers}", DownloadRoute.PROVIDER_DOWNLOAD_ACTION),
                    )
                }
            }
        }

        // In-process server: it only answers its own fictitious host (checked in serve()).
        override fun transport(isAllowed: (String) -> Boolean): DownloadTransport =
            DownloadTransport { url, offset, validator -> serve(url, offset, validator) }
    }

    private fun serve(url: String, offset: Long, validator: String?): DownloadResponse {
        val uri = URI(url)
        if (uri.scheme != "https" || uri.host != HOST) throw AcquisitionException(AcquisitionException.Reason.PROVIDER, "Unsupported location.")
        val segments = uri.path.trim('/').split('/')
        val offer = segments.getOrNull(2)?.toIntOrNull() ?: return empty(404)
        val file = File(dir, if (segments[0] == "captions") "source.vtt" else "source.mp4")
        if (!file.isFile) return empty(404)
        if (synchronized(this) { offer in expired }) return empty(403)
        val etag = "\"sim-${file.length()}-${file.lastModified()}\""
        val total = file.length()
        val noRange = consume("no_range")
        val ranged = offset > 0 && !noRange && (validator == null || validator == etag)
        if (ranged && offset >= total) return empty(416)
        val start = if (ranged) offset else 0L
        val dropAt = File(dir, "drop_at").takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull()
        val expireAfter = File(dir, "expire_after").takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull()
        val rate = File(dir, "rate").takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull()?.coerceAtLeast(16_384) ?: 3_000_000L
        val raf = RandomAccessFile(file, "r").apply { seek(start) }
        val body = object : InputStream() {
            var position = start
            var sentHere = 0L
            override fun read(): Int = throw UnsupportedOperationException()
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (dropAt != null && position >= dropAt && File(dir, "drop_at").delete()) throw IOException("Simulated connection loss")
                if (expireAfter != null && sentHere >= expireAfter && File(dir, "expire_after").delete()) {
                    synchronized(this@Simulated) { expired += offer }
                    throw IOException("Simulated expired link")
                }
                val chunk = minOf(len.toLong(), 64L * 1024, total - position).toInt()
                if (chunk <= 0) return -1
                val n = raf.read(b, off, chunk)
                if (n < 0) return -1
                position += n
                sentHere += n
                Thread.sleep((n * 1000L / rate).coerceAtLeast(1))
                return n
            }

            override fun close() = raf.close()
        }
        return DownloadResponse(
            code = if (ranged) 206 else 200,
            contentLength = total - start,
            range = if (ranged) ContentRange(start, total - 1, total) else null,
            validator = etag,
            contentType = if (file.name.endsWith(".vtt")) "text/vtt" else "video/mp4",
            body = body,
            onClose = {},
        )
    }

    private fun consume(name: String): Boolean = File(dir, name).let { it.exists() && it.delete() }

    private fun empty(code: Int) = DownloadResponse(code, 0, null, null, "text/plain", ByteArray(0).inputStream(), {})

    companion object {
        const val COURSE_ID = "_900001_1"
        const val RECORDING_ID = "5e5e5e5e5e5e5e5e5e5e5e5e5e5e5e5e"
        const val HOST = "simulated-collaborate.invalid"
    }
}
