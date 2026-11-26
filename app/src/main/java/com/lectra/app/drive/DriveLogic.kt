package com.lectra.app.drive

import com.lectra.app.media.MediaOutput
import java.util.Properties

/** The only Google scope Lectra ever requests. */
const val DRIVE_FILE_SCOPE = "https://www.googleapis.com/auth/drive.file"
const val FOLDER_MIME = "application/vnd.google-apps.folder"

/**
 * A Google account the user connected. The email comes from Drive itself
 * (owner of the folder Lectra created), never from a sign-in scope. The
 * destination folder is chosen per account.
 */
data class DriveAccount(
    val email: String,
    val displayName: String = "",
    /** Destination root for this account; null = "My Drive/Lectra" created by Lectra. */
    val folderId: String? = null,
    val folderName: String? = null,
    /** "My Drive/Lectra" folder created by Lectra for this account, once known. */
    val defaultFolderId: String? = null,
)

/** Connected accounts and the active one (plain properties file, testable on the JVM). */
object DriveAccountsCodec {
    fun encode(accounts: List<DriveAccount>, active: String?): Properties = Properties().apply {
        this["version"] = "1"
        active?.let { this["active"] = it }
        this["count"] = accounts.size.toString()
        accounts.forEachIndexed { i, a ->
            this["a.$i.email"] = a.email
            this["a.$i.name"] = a.displayName
            a.folderId?.let { this["a.$i.folderId"] = it }
            a.folderName?.let { this["a.$i.folderName"] = it }
            a.defaultFolderId?.let { this["a.$i.defaultFolderId"] = it }
        }
    }

    fun decode(p: Properties): Pair<List<DriveAccount>, String?> {
        if (p.getProperty("version") != "1") return emptyList<DriveAccount>() to null
        val accounts = (0 until (p.getProperty("count")?.toIntOrNull() ?: 0)).mapNotNull { i ->
            val email = p.getProperty("a.$i.email") ?: return@mapNotNull null
            DriveAccount(email, p.getProperty("a.$i.name").orEmpty(), p.getProperty("a.$i.folderId"), p.getProperty("a.$i.folderName"), p.getProperty("a.$i.defaultFolderId"))
        }.distinctBy { it.email.lowercase() }
        val active = p.getProperty("active")?.takeIf { email -> accounts.any { it.email.equals(email, ignoreCase = true) } }
        return accounts to (active ?: accounts.firstOrNull()?.email)
    }
}

/** Pure account list operations (used by [DriveAccountsStore], unit-tested). */
object DriveAccountsOps {
    fun upsert(s: DriveAccounts, account: DriveAccount, makeActive: Boolean): DriveAccounts {
        val existing = s.find(account.email)
        val merged = existing?.copy(
            displayName = account.displayName.ifBlank { existing.displayName },
            defaultFolderId = account.defaultFolderId ?: existing.defaultFolderId,
        ) ?: account
        val others = s.accounts.filterNot { it.email.equals(account.email, true) }
        return s.copy(accounts = others + merged, active = if (makeActive || s.active == null) merged.email else s.active)
    }

    /** Switching never touches the other accounts. */
    fun setActive(s: DriveAccounts, email: String): DriveAccounts = if (s.find(email) != null) s.copy(active = s.find(email)!!.email) else s

    fun setFolder(s: DriveAccounts, email: String, folderId: String?, folderName: String?): DriveAccounts =
        s.copy(accounts = s.accounts.map { if (it.email.equals(email, true)) it.copy(folderId = folderId, folderName = folderName) else it })

    fun setDefaultFolder(s: DriveAccounts, email: String, folderId: String): DriveAccounts =
        s.copy(accounts = s.accounts.map { if (it.email.equals(email, true)) it.copy(defaultFolderId = folderId) else it })

    fun remove(s: DriveAccounts, email: String): DriveAccounts {
        val rest = s.accounts.filterNot { it.email.equals(email, true) }
        return s.copy(accounts = rest, active = if (s.active.equals(email, true)) rest.firstOrNull()?.email else s.active)
    }
}

/** One folder level of the Drive tree, identified by a stable key stored in its appProperties. */
data class FolderLevel(val key: String, val name: String)

object DriveNames {
    const val ROOT = "Lectra"
    const val LOCAL_IMPORTS = "Local imports"
    const val KEY = "lectraKey"
    const val JOB = "lectraJob"
    const val OUTPUT = "lectraOutput"
    private const val MAX_NAME = 120

    /** Drive accepts most characters; keep names readable, single-line and bounded. */
    fun clean(name: String): String =
        name.replace(Regex("[\\u0000-\\u001f/\\\\]"), " ").replace(Regex("\\s+"), " ").trim().take(MAX_NAME).ifBlank { "Untitled" }

    fun fileName(output: MediaOutput, partial: Boolean = false): String = when (output) {
        MediaOutput.VIDEO_MP4 -> "Video.mp4"
        MediaOutput.AUDIO_M4A -> "Audio.m4a"
        MediaOutput.WHISPER_WAV -> "Audio 16 kHz.wav"
        MediaOutput.TRANSCRIPT_TXT -> if (partial) "Transcript (partial).txt" else "Transcript.txt"
    }

    /**
     * Folders under the chosen root. Blackboard recordings:
     * Module / Recording title; local files: Local imports / File title. Keys
     * are stable IDs (course ID, recording ID or job ID), so two recordings
     * with the same title never share a folder and a retry finds its folder.
     */
    fun folderPlan(courseId: String?, courseName: String?, recordingId: String?, jobId: String, title: String): List<FolderLevel> =
        if (recordingId != null && courseId != null) {
            listOf(FolderLevel("module:$courseId", clean(courseName ?: courseId)), FolderLevel("recording:$recordingId", clean(title)))
        } else {
            listOf(FolderLevel("local-imports", LOCAL_IMPORTS), FolderLevel("job:$jobId", clean(title)))
        }

    /** "Transcript.txt" → "Transcript (2).txt" when the name is taken by something Lectra must not overwrite. */
    fun uniqueName(desired: String, taken: Collection<String>): String {
        val lower = taken.map { it.lowercase() }.toSet()
        if (desired.lowercase() !in lower) return desired
        val dot = desired.lastIndexOf('.').takeIf { it > 0 } ?: desired.length
        val base = desired.substring(0, dot)
        val ext = desired.substring(dot)
        var n = 2
        while ("$base ($n)$ext".lowercase() in lower) n++
        return "$base ($n)$ext"
    }

    /** Transcript first (smallest, most useful), then audio, then video. */
    fun uploadOrder(outputs: Collection<MediaOutput>): List<MediaOutput> =
        outputs.sortedBy {
            when (it) {
                MediaOutput.TRANSCRIPT_TXT -> 0
                MediaOutput.AUDIO_M4A -> 1
                MediaOutput.VIDEO_MP4 -> 2
                MediaOutput.WHISPER_WAV -> 3
            }
        }

    /** Escapes a value for a Drive search query (single quotes and backslashes). */
    fun queryValue(value: String): String = value.replace("\\", "\\\\").replace("'", "\\'")

    fun folderLink(folderId: String) = "https://drive.google.com/drive/folders/$folderId"
}

/** Resumable upload protocol helpers (Drive API v3, `uploadType=resumable`). */
object ResumableUpload {
    /** Drive requires chunk sizes in multiples of 256 KiB (except the last one). */
    const val CHUNK = 8 * 1024 * 1024
    init {
        require(CHUNK % (256 * 1024) == 0)
    }

    /** Next byte to send after a 308 response: from "Range: bytes=0-12345", or 0 when nothing was stored. */
    fun nextOffset(rangeHeader: String?): Long {
        val m = Regex("bytes=0-(\\d+)").find(rangeHeader ?: return 0L) ?: return 0L
        return m.groupValues[1].toLong() + 1
    }

    /** Content-Range header of a chunk; an empty chunk asks Drive for the upload status. */
    fun contentRange(offset: Long, length: Int, total: Long): String =
        if (length == 0) "bytes */$total" else "bytes $offset-${offset + length - 1}/$total"
}

/** What Lectra does after a failed Drive call. */
enum class DriveFailure {
    /** Token expired or revoked: get a new one silently, else ask the user. */
    AUTH,
    /** Not enough Drive storage: the user must free space. */
    QUOTA,
    /** Rate limit or server error: wait and retry. */
    RETRY,
    /** The resumable session is gone: start a new session for this file. */
    SESSION_LOST,
    /** The destination folder was deleted or access to it was removed. */
    NOT_FOUND,
    /** Anything else: stop and report. */
    FATAL,
}

object DriveErrors {
    fun classify(status: Int, body: String?, uploadSession: Boolean = false): DriveFailure {
        val reason = body.orEmpty()
        return when {
            status == 401 -> DriveFailure.AUTH
            status == 403 && ("storageQuotaExceeded" in reason || "quotaExceeded" in reason && "storage" in reason) -> DriveFailure.QUOTA
            status == 403 && ("rateLimitExceeded" in reason || "userRateLimitExceeded" in reason) -> DriveFailure.RETRY
            status == 429 || status >= 500 -> DriveFailure.RETRY
            status == 404 && uploadSession -> DriveFailure.SESSION_LOST
            status == 410 -> DriveFailure.SESSION_LOST
            status == 404 -> DriveFailure.NOT_FOUND
            else -> DriveFailure.FATAL
        }
    }

    /** Exponential backoff with a cap: 2 s, 4 s, 8 s … up to 64 s. */
    fun backoffMs(attempt: Int): Long = (2_000L shl attempt.coerceIn(0, 5))
}
