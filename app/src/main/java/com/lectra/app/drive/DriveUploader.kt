package com.lectra.app.drive

import com.lectra.app.media.MediaOutput
import com.lectra.app.work.JobOutputRef
import com.lectra.app.work.JobRecord
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

/** Upload outcomes that change the job's status. Messages are safe to show. */
open class UploadStop(message: String) : Exception(message)
class AuthRequired : UploadStop("Google needs you to sign in again.")
class WaitingForWifi : UploadStop("Waiting for Wi-Fi (Settings: Wi-Fi only).")
class DriveFull : UploadStop("Google Drive is full. Free some space, then retry.")
class FolderUnavailable : UploadStop("The Google Drive folder is no longer available. Choose another folder in Settings, then retry.")
class UploadInterrupted(message: String) : UploadStop(message)
class UploadFailed(message: String) : UploadStop(message)

/** Access tokens for one account. [token] throws [AuthRequired] when Google needs the user. */
interface DriveTokens {
    suspend fun token(email: String): String
    suspend fun invalidate(token: String)
}

/** Reads the job's local files (content URIs in the app). The caller closes the stream. */
fun interface LocalFiles {
    suspend fun open(ref: JobOutputRef): InputStream
}

/**
 * Uploads a processed job's files to the job's Google account and folder:
 * Root/Module/Recording or Root/Local imports/File title. Transcript first.
 * Each file uses a resumable session saved in the job record, so an
 * interrupted upload continues where it stopped, and a retry never creates a
 * second copy (files carry the job ID and output in their appProperties).
 * A file counts as uploaded only when Drive's MD5 and size match the local
 * file. Free of Android types so that it runs against a simulated Drive in
 * unit tests.
 */
class DriveUploader(
    private val account: DriveAccount,
    private val tokens: DriveTokens,
    private val files: LocalFiles,
    private val transport: DriveTransport,
    private val wifiOnly: Boolean,
    private val isMetered: () -> Boolean,
    /** Remembers the account's "My Drive/Lectra" folder once created. */
    private val saveDefaultRoot: suspend (email: String, folderId: String) -> Unit,
    /** Saves the job after every meaningful change (session, offset, file ID). */
    private val persist: suspend (JobRecord) -> JobRecord,
    /** Bytes confirmed by Drive across all files of the job, and the total. */
    private val onProgress: (sent: Long, total: Long) -> Unit,
    private val chunkSize: Int = ResumableUpload.CHUNK,
    private val sleep: suspend (Long) -> Unit = { delay(it) },
) {
    private var token: String? = null

    suspend fun upload(start: JobRecord): JobRecord {
        var job = start
        if (wifiOnly && isMetered()) throw WaitingForWifi()
        val rootId = call { api -> resolveRoot(api, job) }
        val folderId = call { api -> ensureJobFolder(api, rootId, job) }
        job = persist(job.copy(driveFolderId = folderId, driveFolderLink = DriveNames.folderLink(folderId)))
        val pending = DriveNames.uploadOrder(job.results.filter { !it.driveVerified && !it.localDeleted }.map { it.output })
        val sizes = job.results.associate { it.output to it.sizeBytes }
        val total = job.results.sumOf { it.sizeBytes }
        var done = job.results.filter { it.driveVerified }.sumOf { it.sizeBytes }
        onProgress(done, total)
        for (output in pending) {
            job = uploadOne(job, output, folderId) { sent -> onProgress(done + sent, total) }
            done += sizes[output] ?: 0
            onProgress(done, total)
        }
        return job
    }

    /** Checks once more, just before a local deletion, that Drive still holds the same file. */
    suspend fun stillOnDrive(ref: JobOutputRef): Boolean {
        val id = ref.driveFileId ?: return false
        return runCatching {
            val (size, md5) = digest(ref)
            val item = call { api -> api.get(id) }
            !item.trashed && matches(item, size, md5)
        }.getOrDefault(false)
    }

    /** The job's root: the folder chosen when it was created, else the account's "My Drive/Lectra". */
    private suspend fun resolveRoot(api: DriveApi, job: JobRecord): String {
        job.driveRootId?.let { id ->
            val item = try {
                api.get(id)
            } catch (e: DriveHttpException) {
                if (e.failure == DriveFailure.NOT_FOUND) throw FolderUnavailable() else throw e
            }
            if (item.trashed) throw FolderUnavailable()
            return id
        }
        return ensureDefaultRoot(api, account, saveDefaultRoot)
    }

    private suspend fun ensureJobFolder(api: DriveApi, rootId: String, job: JobRecord): String {
        job.driveFolderId?.let { id ->
            val item = runCatching { api.get(id) }.getOrNull()
            if (item != null && !item.trashed) return id
        }
        var parent = rootId
        for (level in DriveNames.folderPlan(job.courseId, job.courseName, job.recordingId, job.id, job.title)) {
            parent = api.findByKey(parent, level.key)?.id ?: api.createFolder(
                DriveNames.uniqueName(level.name, api.childNames(parent)), parent, mapOf(DriveNames.KEY to level.key),
            ).id
        }
        return parent
    }

    private suspend fun uploadOne(start: JobRecord, output: MediaOutput, folderId: String, onSent: (Long) -> Unit): JobRecord {
        var job = start
        val ref0 = job.results.first { it.output == output }
        val (size, md5) = digest(ref0)
        fun update(transform: (JobOutputRef) -> JobOutputRef) = job.copy(results = job.results.map { if (it.output == output) transform(it) else it })

        // Already confirmed earlier, or uploaded before the record was saved: never upload twice.
        val existing = call { api ->
            ref0.driveFileId?.let { id -> runCatching { api.get(id) }.getOrNull()?.takeIf { !it.trashed } }
                ?: api.findUpload(folderId, job.id, output.name)
        }
        if (existing != null && matches(existing, size, md5)) {
            return persist(update { it.copy(driveFileId = existing.id, driveVerified = true, uploadSession = null, uploadedBytes = size) })
        }

        var session = ref0.uploadSession
        var offset = 0L
        if (session != null) {
            val resumed = try {
                call { api -> api.status(session!!, size) }
            } catch (e: DriveHttpException) {
                if (e.failure == DriveFailure.SESSION_LOST) null else throw e
            }
            when (resumed) {
                is ChunkResult.Done -> return finish(job, output, resumed.item, size, md5)
                is ChunkResult.Incomplete -> offset = resumed.nextOffset
                null -> session = null
            }
        }
        if (session == null) {
            val name = call { api -> DriveNames.uniqueName(DriveNames.fileName(output, ref0.partial), api.childNames(folderId)) }
            session = call { api ->
                api.startUpload(
                    name, output.mimeType, folderId, size,
                    mapOf(DriveNames.KEY to "file:${job.id}:${output.name}", DriveNames.JOB to job.id, DriveNames.OUTPUT to output.name),
                )
            }
            offset = 0
            job = persist(update { it.copy(uploadSession = session, uploadedBytes = 0) })
        }
        onSent(offset)

        val buffer = ByteArray(chunkSize)
        var input = openAt(ref0, offset)
        try {
            while (true) {
                currentCoroutineContext().ensureActive()
                if (wifiOnly && isMetered()) throw WaitingForWifi()
                val length = readFully(input, buffer)
                val sent = offset
                val result = try {
                    call { api -> api.putChunk(session!!, buffer, length, sent, size) }
                } catch (e: UploadStop) {
                    // Keep the confirmed offset for the next run.
                    persist(update { it.copy(uploadedBytes = offset) })
                    throw e
                } catch (e: DriveHttpException) {
                    if (e.failure != DriveFailure.SESSION_LOST) throw e
                    // The session expired mid-upload: forget it, the next retry starts a new one.
                    persist(update { it.copy(uploadSession = null, uploadedBytes = 0) })
                    throw UploadInterrupted("The upload session expired. Retry starts this file again.")
                }
                when (result) {
                    is ChunkResult.Done -> return finish(job, output, result.item, size, md5)
                    is ChunkResult.Incomplete -> {
                        if (result.nextOffset != offset + length) {
                            // Drive kept a different amount than sent: continue from what it confirmed.
                            input.close()
                            input = openAt(ref0, result.nextOffset)
                        }
                        offset = result.nextOffset
                        onSent(offset)
                        job = persist(update { it.copy(uploadedBytes = offset) })
                    }
                }
            }
        } finally {
            input.close()
        }
    }

    private suspend fun finish(job: JobRecord, output: MediaOutput, item: DriveItem, size: Long, md5: String): JobRecord {
        if (!matches(item, size, md5)) {
            persist(job.copy(results = job.results.map { if (it.output == output) it.copy(uploadSession = null, uploadedBytes = 0) else it }))
            throw UploadFailed("Google Drive received a different file (integrity check failed). The phone copy is kept.")
        }
        return persist(job.copy(results = job.results.map {
            if (it.output == output) it.copy(driveFileId = item.id, driveVerified = true, uploadSession = null, uploadedBytes = size) else it
        }))
    }

    /** Drive must report both size and checksum for every uploaded media or text file. */
    private fun matches(item: DriveItem, size: Long, md5: String): Boolean =
        !item.trashed && item.size == size && md5.equals(item.md5, ignoreCase = true)

    /** Runs a Drive call with a valid token, renewing it once, and retrying network and server errors. */
    private suspend fun <T> call(block: suspend (DriveApi) -> T): T {
        var renewed = false
        var attempt = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            val current = token ?: tokens.token(account.email).also { token = it }
            try {
                return block(DriveApi(current, transport))
            } catch (e: DriveHttpException) {
                when (e.failure) {
                    DriveFailure.AUTH -> {
                        if (renewed) throw AuthRequired()
                        tokens.invalidate(current)
                        token = null
                        renewed = true
                    }
                    DriveFailure.QUOTA -> throw DriveFull()
                    DriveFailure.RETRY -> {
                        if (++attempt > MAX_RETRIES) throw UploadInterrupted("Google Drive is busy. The upload continues where it stopped on retry.")
                        sleep(DriveErrors.backoffMs(attempt))
                    }
                    DriveFailure.NOT_FOUND -> throw FolderUnavailable()
                    DriveFailure.SESSION_LOST -> throw e
                    DriveFailure.FATAL -> throw UploadFailed("Google Drive refused the upload (HTTP ${e.status}).")
                }
            } catch (e: IOException) {
                if (wifiOnly && isMetered()) throw WaitingForWifi()
                if (++attempt > MAX_RETRIES) throw UploadInterrupted("The connection was lost. The upload continues where it stopped on retry.")
                sleep(DriveErrors.backoffMs(attempt))
            }
        }
    }

    private suspend fun digest(ref: JobOutputRef): Pair<Long, String> {
        val md = MessageDigest.getInstance("MD5")
        var size = 0L
        files.open(ref).use { input ->
            val buffer = ByteArray(1024 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                md.update(buffer, 0, n)
                size += n
            }
        }
        return size to md.digest().joinToString("") { "%02x".format(it) }
    }

    /** Opens the local file at [offset]. The caller closes the stream. */
    private suspend fun openAt(ref: JobOutputRef, offset: Long): InputStream {
        val input = files.open(ref)
        try {
            var skipped = 0L
            while (skipped < offset) {
                val n = input.skip(offset - skipped)
                if (n <= 0) {
                    if (input.read() < 0) break
                    skipped++
                } else {
                    skipped += n
                }
            }
            return input
        } catch (t: Throwable) {
            input.close()
            throw t
        }
    }

    private fun readFully(input: InputStream, buffer: ByteArray): Int {
        var n = 0
        while (n < buffer.size) {
            val r = input.read(buffer, n, buffer.size - n)
            if (r < 0) break
            n += r
        }
        return n
    }

    companion object {
        private const val MAX_RETRIES = 5

        /** "My Drive/Lectra" for this account, created once by Lectra and remembered. */
        suspend fun ensureDefaultRoot(api: DriveApi, account: DriveAccount, save: suspend (String, String) -> Unit): String {
            account.defaultFolderId?.let { id ->
                val item = runCatching { api.get(id) }.getOrNull()
                if (item != null && !item.trashed) return id
            }
            val id = api.findByKey("root", "root")?.id
                ?: api.createFolder(DriveNames.uniqueName(DriveNames.ROOT, api.childNames("root")), "root", mapOf(DriveNames.KEY to "root")).id
            save(account.email, id)
            return id
        }

        /**
         * After Google's account chooser: asks Drive which account the token
         * belongs to (`about.get`, allowed with drive.file), because the
         * authorization result does not say. Nothing is created in Drive; the
         * "Lectra" folder is created at the first upload. Only if Drive hides
         * the email does Lectra fall back to the owner of its own folder.
         */
        suspend fun identify(api: DriveApi): DriveAccount {
            val user = api.user()
            user.email?.let { return DriveAccount(email = it, displayName = user.displayName.orEmpty()) }
            val root = api.findByKey("root", "root")
                ?: api.createFolder(DriveNames.uniqueName(DriveNames.ROOT, api.childNames("root")), "root", mapOf(DriveNames.KEY to "root"))
            val owned = if (root.ownerEmail != null) root else api.get(root.id)
            val email = owned.ownerEmail ?: throw UploadFailed("Google Drive did not tell which account was chosen.")
            return DriveAccount(email = email, displayName = owned.ownerName.orEmpty(), defaultFolderId = root.id)
        }
    }
}
