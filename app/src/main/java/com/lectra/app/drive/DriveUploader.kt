package com.lectra.app.drive

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import androidx.core.net.toUri
import com.lectra.app.work.JobOutputRef
import com.lectra.app.work.JobRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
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

/**
 * Uploads a processed job's files to the job's Google account and folder:
 * Lectra/Module/Recording or Lectra/Local imports/File title. Transcript
 * first. Each file uses a resumable session saved in the job record, so an
 * interrupted upload continues where it stopped, and a retry never creates a
 * second copy (files carry the job ID and output in their appProperties).
 * A file counts as uploaded only when Drive's MD5 and size match the local
 * file.
 */
class DriveUploader(
    private val context: Context,
    private val account: DriveAccount,
    private val wifiOnly: Boolean,
    /** Saves the job after every meaningful change (session, offset, file ID). */
    private val persist: suspend (JobRecord) -> JobRecord,
    /** Bytes confirmed by Drive across all files of the job, and the total. */
    private val onProgress: (sent: Long, total: Long) -> Unit,
) {
    private var token: String? = null

    suspend fun upload(start: JobRecord): JobRecord {
        var job = start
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

    /** The job's root: the folder chosen when it was created, else the account's "My Drive/Lectra". */
    private suspend fun resolveRoot(api: DriveApi, job: JobRecord): String {
        job.driveRootId?.let { id ->
            val item = runCatching { api.get(id) }.getOrElse { e ->
                if (e is DriveHttpException && e.failure == DriveFailure.NOT_FOUND) throw FolderUnavailable() else throw e
            }
            if (item.trashed) throw FolderUnavailable()
            return id
        }
        return ensureDefaultRoot(context, api, account)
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

    private suspend fun uploadOne(start: JobRecord, output: com.lectra.app.media.MediaOutput, folderId: String, onSent: (Long) -> Unit): JobRecord {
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
            when (val r = runCatching { call { api -> api.status(session!!, size) } }.getOrElse { e ->
                if (e is DriveHttpException && e.failure == DriveFailure.SESSION_LOST) null else throw e
            }) {
                is ChunkResult.Done -> return finish(job, output, r.item, size, md5)
                is ChunkResult.Incomplete -> offset = r.nextOffset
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

        val buffer = ByteArray(ResumableUpload.CHUNK)
        var input = open(ref0, offset)
        try {
            while (true) {
                currentCoroutineContext().ensureActive()
                if (wifiOnly && isMetered()) throw WaitingForWifi()
                val length = readFully(input, buffer)
                val result = call { api -> api.putChunk(session!!, buffer, length, offset, size) }
                when (result) {
                    is ChunkResult.Done -> return finish(job, output, result.item, size, md5)
                    is ChunkResult.Incomplete -> {
                        if (result.nextOffset != offset + length) {
                            // Drive kept fewer bytes than sent: continue from what it confirmed.
                            input.close()
                            input = open(ref0, result.nextOffset)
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

    private suspend fun finish(job: JobRecord, output: com.lectra.app.media.MediaOutput, item: DriveItem, size: Long, md5: String): JobRecord {
        if (!matches(item, size, md5)) {
            throw UploadFailed("Google Drive received a different file (integrity check failed). The phone copy is kept.")
        }
        return persist(job.copy(results = job.results.map {
            if (it.output == output) it.copy(driveFileId = item.id, driveVerified = true, uploadSession = null, uploadedBytes = size) else it
        }))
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

    /** MD5 when Drive reports one (binary files), always the size. */
    private fun matches(item: DriveItem, size: Long, md5: String): Boolean =
        item.size == size && (item.md5 == null || item.md5.equals(md5, ignoreCase = true))

    /** Runs a Drive call with a valid token, refreshing it once, and retrying network and server errors. */
    private suspend fun <T> call(block: suspend (DriveApi) -> T): T {
        var refreshed = false
        var attempt = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            val api = DriveApi(token ?: freshToken())
            try {
                return block(api)
            } catch (e: DriveHttpException) {
                when (e.failure) {
                    DriveFailure.AUTH -> {
                        if (refreshed) throw AuthRequired()
                        token?.let { DriveAuth.clearToken(context, it) }
                        token = null
                        refreshed = true
                    }
                    DriveFailure.QUOTA -> throw DriveFull()
                    DriveFailure.RETRY -> {
                        if (++attempt > MAX_RETRIES) throw UploadInterrupted("Google Drive is busy. The upload will continue on retry.")
                        delay(DriveErrors.backoffMs(attempt))
                    }
                    DriveFailure.NOT_FOUND -> throw FolderUnavailable()
                    DriveFailure.SESSION_LOST -> throw e
                    DriveFailure.FATAL -> throw UploadFailed("Google Drive refused the upload (HTTP ${e.status}).")
                }
            } catch (e: IOException) {
                if (wifiOnly && isMetered()) throw WaitingForWifi()
                if (++attempt > MAX_RETRIES) throw UploadInterrupted("The connection was lost. The upload continues where it stopped on retry.")
                delay(DriveErrors.backoffMs(attempt))
            }
        }
    }

    private suspend fun freshToken(): String = when (val outcome = DriveAuth.token(context, account.email)) {
        is AuthOutcome.Granted -> outcome.accessToken.also { token = it }
        is AuthOutcome.NeedsUser -> throw AuthRequired()
        is AuthOutcome.Failed -> throw UploadInterrupted(outcome.message)
    }

    private suspend fun digest(ref: JobOutputRef): Pair<Long, String> = withContext(Dispatchers.IO) {
        val md = MessageDigest.getInstance("MD5")
        var size = 0L
        val stream = context.contentResolver.openInputStream(ref.contentUri.toUri())
            ?: throw UploadFailed("The file ${ref.fileName} is no longer on the phone.")
        stream.use { input ->
            val buffer = ByteArray(1024 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                md.update(buffer, 0, n)
                size += n
            }
        }
        size to md.digest().joinToString("") { "%02x".format(it) }
    }

    /** Opens the local file at [offset]. The caller closes the stream (see uploadOne's finally). */
    @SuppressLint("Recycle")
    private suspend fun open(ref: JobOutputRef, offset: Long): InputStream = withContext(Dispatchers.IO) {
        val input = context.contentResolver.openInputStream(ref.contentUri.toUri())
            ?: throw UploadFailed("The file ${ref.fileName} is no longer on the phone.")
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
            input
        } catch (t: Throwable) {
            input.close()
            throw t
        }
    }

    private suspend fun readFully(input: InputStream, buffer: ByteArray): Int = withContext(Dispatchers.IO) {
        var n = 0
        while (n < buffer.size) {
            val r = input.read(buffer, n, buffer.size - n)
            if (r < 0) break
            n += r
        }
        n
    }

    private fun isMetered(): Boolean = context.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered ?: true

    companion object {
        private const val MAX_RETRIES = 5

        /** "My Drive/Lectra" for this account, created once by Lectra and remembered. */
        suspend fun ensureDefaultRoot(context: Context, api: DriveApi, account: DriveAccount): String {
            account.defaultFolderId?.let { id ->
                val item = runCatching { api.get(id) }.getOrNull()
                if (item != null && !item.trashed) return id
            }
            val id = api.findByKey("root", "root")?.id
                ?: api.createFolder(DriveNames.uniqueName(DriveNames.ROOT, api.childNames("root")), "root", mapOf(DriveNames.KEY to "root")).id
            DriveAccountsStore.get(context).setDefaultFolder(account.email, id)
            return id
        }
    }
}

