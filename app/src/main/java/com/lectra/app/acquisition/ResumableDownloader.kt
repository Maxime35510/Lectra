package com.lectra.app.acquisition

import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.Properties
import kotlin.coroutines.coroutineContext

/** One HTTP response from a [DownloadTransport]. Header values never contain credentials; the URL is not kept. */
class DownloadResponse(
    val code: Int,
    /** Length of this response body, or null. */
    val contentLength: Long?,
    /** `Content-Range: bytes start-end/total` parsed, or null. */
    val range: ContentRange?,
    /** ETag or Last-Modified, used with If-Range so a changed file is never appended to an old part. */
    val validator: String?,
    val contentType: String?,
    val body: InputStream,
    private val onClose: () -> Unit,
) {
    fun close() {
        runCatching { body.close() }
        runCatching { onClose() }
    }
}

data class ContentRange(val start: Long, val end: Long, val total: Long?) {
    companion object {
        /** Parses `bytes 100-199/1000` or with an unknown total (an asterisk). Returns null for anything else. */
        fun parse(value: String?): ContentRange? {
            val m = Regex("""^\s*bytes\s+(\d{1,19})-(\d{1,19})/(\d{1,19}|\*)\s*$""").find(value ?: return null) ?: return null
            val start = m.groupValues[1].toLongOrNull() ?: return null
            val end = m.groupValues[2].toLongOrNull() ?: return null
            if (end < start) return null
            val total = m.groupValues[3].takeIf { it != "*" }?.toLongOrNull()
            if (total != null && end >= total) return null
            return ContentRange(start, end, total)
        }
    }
}

/**
 * Opens a download URL that the provider itself offered. Implementations
 * follow redirects only to allowed hosts, never log the URL, and send no
 * cookie or token of their own.
 */
fun interface DownloadTransport {
    /** [offset] > 0 asks for `Range: bytes=offset-`, with `If-Range: validator` when known. */
    suspend fun open(url: String, offset: Long, validator: String?): DownloadResponse
}

/** Why an acquisition stopped. The service maps it to a job status and a message. */
class AcquisitionException(val reason: Reason, message: String) : Exception(message) {
    enum class Reason {
        /** The provider no longer offers the download for this recording. */
        NOT_ALLOWED,

        /** The Blackboard session expired: the student must sign in again. */
        SIGNED_OUT,

        /** The provider's page or response changed or did not answer in time. */
        PROVIDER,

        /** Connection lost after several retries; the partial file is kept (resumable). */
        NETWORK,

        /** "Wi-Fi only" is on and the network is metered; the partial file is kept. */
        WAITING_FOR_WIFI,

        STORAGE,

        /** The received file is not the expected media. */
        INVALID_FILE,
    }

    val resumable: Boolean get() = reason == Reason.NETWORK || reason == Reason.WAITING_FOR_WIFI
}

/** What the downloader needs from the phone; kept as functions so the engine runs on the JVM in tests. */
class DownloadEnvironment(
    val freeBytes: () -> Long,
    val transferAllowed: () -> Boolean = { true },
    /** Waits between retries; replaced by a no-op in tests. */
    val pause: suspend (Long) -> Unit = { delay(it) },
)

/**
 * Resumable, verified download of a provider-offered file into private
 * staging, in the spirit of a generic HTTP download manager:
 *
 * - the data goes to `<name>.part`; the expected size and the file's
 *   validator (ETag / Last-Modified) are kept next to it in `download.properties`
 *   (never the URL);
 * - after a cut, the transfer continues with `Range: bytes=<done>-` and
 *   `If-Range`; a server that answers 200 (range ignored or file changed)
 *   restarts the part from zero instead of corrupting it;
 * - an expired offer (401/403/410) asks [offer] for a fresh one: the provider's
 *   own download action runs again in the student's session; Lectra never
 *   extends or replays a token;
 * - a response that is an HTML page (sign-in, error) is rejected;
 * - the final size must match the announced size before the part is renamed.
 *
 * One connection at a time: the provider's servers are not hammered, and a
 * phone gains little from parallel connections on a single CDN object.
 */
class ResumableDownloader(
    private val transport: DownloadTransport,
    private val environment: DownloadEnvironment,
    private val maxBytes: Long = MAX_BYTES,
    private val reserveBytes: Long = RESERVE_BYTES,
) {
    /**
     * Downloads into [target] (final name). [offer] returns a fresh offered
     * URL each time it is called. [expectMedia] checks the MP4/M4A signature.
     * Returns the final size.
     */
    suspend fun download(
        target: File,
        offer: suspend () -> String,
        expectMedia: Boolean,
        onProgress: (done: Long, total: Long?) -> Unit,
    ): Long {
        if (target.isFile && target.length() > 0) return target.length()
        val part = File(target.parentFile, target.name + PART_SUFFIX)
        val metaFile = File(target.parentFile, META_FILE)
        target.parentFile?.mkdirs()
        var meta = DownloadMeta.load(metaFile).takeIf { part.isFile } ?: DownloadMeta(null, null).also { part.delete() }
        var url: String? = null
        var offers = 0
        var failures = 0
        while (true) {
            coroutineContext.ensureActive()
            if (!environment.transferAllowed()) {
                throw AcquisitionException(AcquisitionException.Reason.WAITING_FOR_WIFI, "Waiting for Wi-Fi to download the recording (Settings › Wi-Fi only).")
            }
            if (url == null) {
                if (offers >= MAX_OFFERS) throw AcquisitionException(AcquisitionException.Reason.PROVIDER, "The download link kept expiring. Try again later.")
                offers++
                url = offer()
            }
            val offset = part.length()
            val response = try {
                transport.open(url, offset, meta.validator.takeIf { offset > 0 })
            } catch (e: IOException) {
                failures = retryOrThrow(failures)
                continue
            }
            val outcome = try {
                handle(response, part, offset, meta, expectMedia, onProgress) { meta = it; it.save(metaFile) }
            } catch (e: IOException) {
                // Connection lost during the body: keep what was written and resume.
                Outcome.Retry
            } finally {
                response.close()
            }
            when (outcome) {
                Outcome.Expired -> url = null
                Outcome.Restart -> { part.delete(); meta = DownloadMeta(null, null); metaFile.delete() }
                // Bytes arrived before the cut: the connection works, so the failure count starts again.
                Outcome.Retry -> failures = retryOrThrow(if (part.length() > offset) 0 else failures)
                Outcome.Done -> {
                    val size = part.length()
                    val expected = meta.total
                    if (size == 0L || (expected != null && size != expected)) {
                        // Should not happen (checked while reading); start again rather than keep a bad file.
                        part.delete()
                        metaFile.delete()
                        throw AcquisitionException(AcquisitionException.Reason.INVALID_FILE, "The download was incomplete.")
                    }
                    if (!part.renameTo(target)) throw AcquisitionException(AcquisitionException.Reason.STORAGE, "The download could not be saved.")
                    metaFile.delete()
                    return size
                }
            }
        }
    }

    private suspend fun retryOrThrow(failures: Int): Int {
        val next = failures + 1
        if (next > MAX_CONSECUTIVE_FAILURES) {
            throw AcquisitionException(AcquisitionException.Reason.NETWORK, "The connection was lost. Resume to continue the download where it stopped.")
        }
        environment.pause(BACKOFF_MS * (1L shl (next - 1).coerceAtMost(4)))
        return next
    }

    private sealed interface Outcome {
        data object Expired : Outcome
        data object Restart : Outcome
        data object Retry : Outcome
        data object Done : Outcome
    }

    private suspend fun handle(
        response: DownloadResponse,
        part: File,
        offset: Long,
        meta: DownloadMeta,
        expectMedia: Boolean,
        onProgress: (Long, Long?) -> Unit,
        saveMeta: (DownloadMeta) -> Unit,
    ): Outcome {
        when (response.code) {
            401, 403, 410 -> return Outcome.Expired
            416 -> return if (meta.total != null && offset == meta.total) Outcome.Done else Outcome.Restart
            in 500..599, 408, 429 -> return Outcome.Retry
            200, 206 -> Unit
            else -> throw AcquisitionException(AcquisitionException.Reason.PROVIDER, "The provider could not supply the file (HTTP ${response.code}).")
        }
        if (response.contentType?.lowercase()?.let { it.startsWith("text/html") || it.startsWith("application/xhtml") } == true) {
            // A sign-in or error page served instead of the file.
            return Outcome.Expired
        }
        val append: Boolean
        val total: Long?
        if (response.code == 206) {
            val range = response.range ?: return Outcome.Restart
            if (range.start != offset) return Outcome.Restart
            if (meta.total != null && range.total != null && range.total != meta.total) return Outcome.Restart
            if (meta.validator != null && response.validator != null && response.validator != meta.validator) return Outcome.Restart
            append = true
            total = range.total ?: meta.total
        } else {
            // 200: the whole file. Anything already in the part is discarded.
            append = false
            total = response.contentLength
        }
        if (total != null && total > maxBytes) throw AcquisitionException(AcquisitionException.Reason.STORAGE, "The recording is too large for Lectra.")
        val start = if (append) offset else 0L
        val remaining = total?.let { it - start }
        val free = environment.freeBytes()
        if (remaining != null && remaining + reserveBytes > free) {
            throw AcquisitionException(AcquisitionException.Reason.STORAGE, "Not enough phone storage for the recording.")
        }
        // Saved before any byte is written, so a cut during this response can resume safely.
        saveMeta(DownloadMeta(total, response.validator ?: meta.validator.takeIf { append }))
        val limit = minOf(maxBytes, start + (free - reserveBytes).coerceAtLeast(0))
        val job = coroutineContext[Job]
        // A blocking read does not see cancellation: closing the response unblocks it.
        val handle = job?.invokeOnCompletion { if (it != null) response.close() }
        try {
            FileOutputStream(part, append).use { out ->
                val buffer = ByteArray(BUFFER)
                var done = start
                var checkedSignature = !expectMedia || start > 0
                var head = ByteArray(0)
                var sinceSync = 0L
                onProgress(done, total)
                while (true) {
                    coroutineContext.ensureActive()
                    val n = response.body.read(buffer)
                    if (n < 0) break
                    if (!checkedSignature) {
                        head += buffer.copyOf(minOf(n, 12 - head.size).coerceAtLeast(0))
                        if (head.size >= 12) {
                            if (!MediaSignature.looksLikeIsoMedia(head)) {
                                throw AcquisitionException(AcquisitionException.Reason.INVALID_FILE, "The provider did not send a video file.")
                            }
                            checkedSignature = true
                        }
                    }
                    done += n
                    if (done > limit) throw AcquisitionException(AcquisitionException.Reason.STORAGE, "Not enough phone storage for the recording.")
                    out.write(buffer, 0, n)
                    sinceSync += n
                    if (sinceSync >= SYNC_EVERY) {
                        out.fd.sync()
                        sinceSync = 0
                    }
                    onProgress(done, total)
                }
                out.fd.sync()
                if (!checkedSignature) throw AcquisitionException(AcquisitionException.Reason.INVALID_FILE, "The provider did not send a video file.")
                if (total != null && done < total) throw IOException("Body ended early")
            }
        } finally {
            handle?.dispose()
        }
        return Outcome.Done
    }

    companion object {
        const val PART_SUFFIX = ".part"
        const val META_FILE = "download.properties"
        const val MAX_BYTES = 12L * 1024 * 1024 * 1024
        const val RESERVE_BYTES = 256L * 1024 * 1024
        private const val BUFFER = 256 * 1024
        private const val SYNC_EVERY = 16L * 1024 * 1024
        private const val MAX_OFFERS = 4
        private const val MAX_CONSECUTIVE_FAILURES = 5
        private const val BACKOFF_MS = 2_000L

        /** True when a resumable partial download exists in [dir]. */
        fun hasPartial(dir: File): Boolean = dir.listFiles().orEmpty().any { it.name.endsWith(PART_SUFFIX) && it.length() > 0 }
    }
}

/** Expected size and validator of a partial download. No URL, no token. */
data class DownloadMeta(val total: Long?, val validator: String?) {
    fun save(file: File) {
        val p = Properties()
        total?.let { p["total"] = it.toString() }
        validator?.take(200)?.let { p["validator"] = it }
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.outputStream().use { p.store(it, "Lectra partial download") }
        if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
    }

    companion object {
        fun load(file: File): DownloadMeta? = runCatching {
            if (!file.isFile) return null
            val p = Properties().apply { file.inputStream().use { load(it) } }
            DownloadMeta(p.getProperty("total")?.toLongOrNull(), p.getProperty("validator"))
        }.getOrNull()
    }
}

object MediaSignature {
    /** ISO base media (MP4, M4A, MOV): bytes 4..7 are `ftyp`, or another top-level box seen first. */
    fun looksLikeIsoMedia(head: ByteArray): Boolean {
        if (head.size < 8) return false
        val type = String(head, 4, 4, Charsets.ISO_8859_1)
        return type in setOf("ftyp", "moov", "mdat", "free", "skip", "wide", "styp")
    }
}
