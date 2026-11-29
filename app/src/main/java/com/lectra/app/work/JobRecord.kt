package com.lectra.app.work

import com.lectra.app.acquisition.DownloadRoute
import com.lectra.app.media.MediaOutput
import com.lectra.app.model.StorageDestination
import java.util.Properties

enum class JobStatus {
    QUEUED, RUNNING, INTERRUPTED, COMPLETED, CANCELLED, FAILED,

    /** Google Drive stage (processing is done; local files exist). */
    UPLOADING, WAITING_FOR_WIFI, UPLOAD_INTERRUPTED, AUTH_REQUIRED, UPLOAD_FAILED;

    val isActive: Boolean
        get() = this == QUEUED || this == RUNNING || this == INTERRUPTED || this == UPLOADING ||
            this == WAITING_FOR_WIFI || this == UPLOAD_INTERRUPTED || this == AUTH_REQUIRED

    /** The upload can be retried without processing the media again. */
    val uploadRetryable: Boolean
        get() = this == WAITING_FOR_WIFI || this == UPLOAD_INTERRUPTED || this == AUTH_REQUIRED || this == UPLOAD_FAILED
}

/** What a job reads. */
enum class SourceKind {
    /** An audio or video file: remux, prepare audio, Whisper. */
    MEDIA,

    /** A WebVTT or SRT captions file: converted to a transcript, no Whisper. */
    SUBTITLES,
}

/**
 * Whether the job must first download its source from the provider
 * (Phase 7.2). [PENDING]: the source file does not exist yet (or only partly,
 * as a resumable `.part`); the service downloads it before processing.
 */
enum class AcquisitionState { NONE, PENDING, DONE }

/** A file a job published. [contentUri] is a MediaStore or Storage Access Framework URI. */
data class JobOutputRef(
    val output: MediaOutput,
    val fileName: String,
    val sizeBytes: Long,
    val contentUri: String,
    val partial: Boolean = false,
    /** Drive file once its upload was confirmed by Drive. */
    val driveFileId: String? = null,
    /** True when Drive's MD5 and size matched the local file. */
    val driveVerified: Boolean = false,
    /** Resumable session URL (a temporary credential: never logged or shown). */
    val uploadSession: String? = null,
    val uploadedBytes: Long = 0,
    /** The phone copy was deleted after a verified upload ("Google Drive" destination). */
    val localDeleted: Boolean = false,
)

/**
 * One processing job in the queue or the history. The specification part
 * (source, outputs, destination, folder) is fixed when the job is created:
 * changing a setting later never changes an existing job silently.
 * Contains no token, cookie or URL query: the source is a local content URI
 * the user picked.
 */
data class JobRecord(
    val id: String,
    val title: String,
    val sourceUri: String,
    val displayName: String,
    val outputs: Set<MediaOutput>,
    val destination: StorageDestination = StorageDestination.PHONE,
    /** Folder chosen in Settings when the job was created; null = Downloads/Lectra. */
    val folderUri: String? = null,
    val durationUs: Long,
    /**
     * Institution the job belongs to ([com.lectra.app.institution.Institution.id]);
     * null for a local file. With [accountKey], [courseId] and [recordingId] it
     * identifies a Blackboard job: institution, account, module, recording.
     */
    val institutionId: String? = null,
    /** Blackboard account the job belongs to (hashed key, within [institutionId]); null for a local file. */
    val accountKey: String? = null,
    /** Collaborate recording ID when the source came from the catalog. */
    val recordingId: String? = null,
    val allowModelDownload: Boolean = false,
    val status: JobStatus = JobStatus.QUEUED,
    /** Position in the queue; smaller runs first. */
    val order: Long = 0,
    val createdAt: Long = 0,
    val startedAt: Long? = null,
    val finishedAt: Long? = null,
    val message: String? = null,
    val results: List<JobOutputRef> = emptyList(),
    /** Media processing finished; a retry only uploads. */
    val processed: Boolean = false,
    /** Google account chosen when the job was created (never changed silently). */
    val googleAccount: String? = null,
    /** Drive folder chosen when the job was created; null = the account's "My Drive/Lectra". */
    val driveRootId: String? = null,
    val driveRootName: String? = null,
    /** "Google Drive" only: delete the phone copy once Drive confirmed the upload. */
    val deleteLocalAfterUpload: Boolean = false,
    /** Blackboard module, for the Drive folder tree. */
    val courseId: String? = null,
    val courseName: String? = null,
    /** The job's own Drive folder (…/Module/Recording) and its link. */
    val driveFolderId: String? = null,
    val driveFolderLink: String? = null,
    val sourceKind: SourceKind = SourceKind.MEDIA,
    /** Identifies the source to prevent processing it twice ([DuplicateCheck]); never a path or URL. */
    val fingerprint: String? = null,
    /** Recording date shown by the provider, for the transcript header. */
    val recordedAt: String? = null,
    /** The source is Lectra's private copy of a shared file, deleted when it is no longer needed. */
    val privateSource: Boolean = false,
    /** Blackboard recording to download before processing; the source URI is then its future private file. */
    val acquisition: AcquisitionState = AcquisitionState.NONE,
    /**
     * How the recording may be acquired, decided when the job was created
     * (checked again when it runs); null for jobs created before Phase 7.6,
     * which used Collaborate's own download.
     */
    val acquisitionRoute: DownloadRoute? = null,
) {
    /** The source still has to be downloaded from Blackboard. */
    val awaitingAcquisition: Boolean get() = acquisition == AcquisitionState.PENDING
    val transcript: JobOutputRef? get() = results.firstOrNull { it.output == MediaOutput.TRANSCRIPT_TXT }
    val usesDrive: Boolean get() = destination.usesGoogleDrive
    val allUploaded: Boolean get() = results.isNotEmpty() && results.all { it.driveVerified }
}

/** Plain-text encoding (java.util.Properties), readable on the JVM for tests. */
object JobRecordCodec {
    private const val VERSION = "1"

    fun encode(record: JobRecord): Properties = Properties().apply {
        this["version"] = VERSION
        this["id"] = record.id
        this["title"] = record.title
        this["sourceUri"] = record.sourceUri
        this["displayName"] = record.displayName
        this["outputs"] = record.outputs.joinToString(",") { it.name }
        this["destination"] = record.destination.name
        record.folderUri?.let { this["folderUri"] = it }
        this["durationUs"] = record.durationUs.toString()
        record.institutionId?.let { this["institutionId"] = it }
        record.accountKey?.let { this["accountKey"] = it }
        record.recordingId?.let { this["recordingId"] = it }
        this["allowModelDownload"] = record.allowModelDownload.toString()
        this["status"] = record.status.name
        this["order"] = record.order.toString()
        this["createdAt"] = record.createdAt.toString()
        record.startedAt?.let { this["startedAt"] = it.toString() }
        record.finishedAt?.let { this["finishedAt"] = it.toString() }
        record.message?.let { this["message"] = it }
        this["results"] = record.results.size.toString()
        record.results.forEachIndexed { i, r ->
            this["result.$i.output"] = r.output.name
            this["result.$i.fileName"] = r.fileName
            this["result.$i.size"] = r.sizeBytes.toString()
            this["result.$i.uri"] = r.contentUri
            this["result.$i.partial"] = r.partial.toString()
            r.driveFileId?.let { this["result.$i.driveId"] = it }
            this["result.$i.verified"] = r.driveVerified.toString()
            r.uploadSession?.let { this["result.$i.session"] = it }
            this["result.$i.uploaded"] = r.uploadedBytes.toString()
            this["result.$i.localDeleted"] = r.localDeleted.toString()
        }
        this["processed"] = record.processed.toString()
        record.googleAccount?.let { this["googleAccount"] = it }
        record.driveRootId?.let { this["driveRootId"] = it }
        record.driveRootName?.let { this["driveRootName"] = it }
        this["deleteLocalAfterUpload"] = record.deleteLocalAfterUpload.toString()
        record.courseId?.let { this["courseId"] = it }
        record.courseName?.let { this["courseName"] = it }
        record.driveFolderId?.let { this["driveFolderId"] = it }
        record.driveFolderLink?.let { this["driveFolderLink"] = it }
        this["sourceKind"] = record.sourceKind.name
        record.fingerprint?.let { this["fingerprint"] = it }
        record.recordedAt?.let { this["recordedAt"] = it }
        this["privateSource"] = record.privateSource.toString()
        this["acquisition"] = record.acquisition.name
        record.acquisitionRoute?.let { this["acquisitionRoute"] = it.name }
    }

    /** Returns null for unreadable or unknown-version content. */
    fun decode(p: Properties): JobRecord? = runCatching {
        if (p.getProperty("version") != VERSION) return null
        val results = (0 until p.getProperty("results", "0").toInt()).map { i ->
            JobOutputRef(
                output = MediaOutput.valueOf(p.getProperty("result.$i.output")),
                fileName = p.getProperty("result.$i.fileName").orEmpty(),
                sizeBytes = p.getProperty("result.$i.size", "0").toLong(),
                contentUri = p.getProperty("result.$i.uri")!!,
                partial = p.getProperty("result.$i.partial").toBoolean(),
                driveFileId = p.getProperty("result.$i.driveId"),
                driveVerified = p.getProperty("result.$i.verified").toBoolean(),
                uploadSession = p.getProperty("result.$i.session"),
                uploadedBytes = p.getProperty("result.$i.uploaded", "0").toLong(),
                localDeleted = p.getProperty("result.$i.localDeleted").toBoolean(),
            )
        }
        JobRecord(
            id = p.getProperty("id")!!,
            title = p.getProperty("title").orEmpty(),
            sourceUri = p.getProperty("sourceUri")!!,
            displayName = p.getProperty("displayName").orEmpty(),
            outputs = p.getProperty("outputs").orEmpty().split(',').filter { it.isNotBlank() }.map { MediaOutput.valueOf(it) }.toSet(),
            destination = StorageDestination.valueOf(p.getProperty("destination", StorageDestination.PHONE.name)),
            folderUri = p.getProperty("folderUri"),
            durationUs = p.getProperty("durationUs", "0").toLong(),
            // Written before multi-institution support: a Blackboard job is PSB Academy's.
            institutionId = com.lectra.app.institution.LegacyJobs.institutionOf(
                p.getProperty("institutionId"),
                isBlackboardJob = p.getProperty("recordingId") != null || p.getProperty("courseId") != null,
            ),
            accountKey = p.getProperty("accountKey"),
            recordingId = p.getProperty("recordingId"),
            allowModelDownload = p.getProperty("allowModelDownload").toBoolean(),
            status = JobStatus.valueOf(p.getProperty("status")),
            order = p.getProperty("order", "0").toLong(),
            createdAt = p.getProperty("createdAt", "0").toLong(),
            startedAt = p.getProperty("startedAt")?.toLong(),
            finishedAt = p.getProperty("finishedAt")?.toLong(),
            message = p.getProperty("message"),
            results = results,
            processed = p.getProperty("processed").toBoolean(),
            googleAccount = p.getProperty("googleAccount"),
            driveRootId = p.getProperty("driveRootId"),
            driveRootName = p.getProperty("driveRootName"),
            deleteLocalAfterUpload = p.getProperty("deleteLocalAfterUpload").toBoolean(),
            courseId = p.getProperty("courseId"),
            courseName = p.getProperty("courseName"),
            driveFolderId = p.getProperty("driveFolderId"),
            driveFolderLink = p.getProperty("driveFolderLink"),
            sourceKind = p.getProperty("sourceKind")?.let { SourceKind.valueOf(it) } ?: SourceKind.MEDIA,
            fingerprint = p.getProperty("fingerprint"),
            recordedAt = p.getProperty("recordedAt"),
            privateSource = p.getProperty("privateSource").toBoolean(),
            acquisition = p.getProperty("acquisition")?.let { runCatching { AcquisitionState.valueOf(it) }.getOrNull() } ?: AcquisitionState.NONE,
            acquisitionRoute = p.getProperty("acquisitionRoute")?.let { runCatching { DownloadRoute.valueOf(it) }.getOrNull() },
        ).takeIf { it.outputs.isNotEmpty() }
    }.getOrNull()
}

/** When a phone copy may be deleted after an upload (unit-tested). */
object LocalCopyPolicy {
    /**
     * Only for the "Google Drive" destination with the setting on, and only
     * for a file Drive confirmed (ID saved, MD5 and size verified). "Phone +
     * Google Drive" always keeps the phone copy. The service also re-checks the
     * Drive file just before deleting.
     */
    fun mayDelete(job: JobRecord, ref: JobOutputRef): Boolean =
        job.destination == StorageDestination.GOOGLE_DRIVE && job.deleteLocalAfterUpload &&
            ref.driveVerified && ref.driveFileId != null && !ref.localDeleted
}

/** Queue rules, kept pure so they are unit-tested. */
object JobQueue {
    /** Queued jobs in the order they will run. */
    fun queued(jobs: List<JobRecord>): List<JobRecord> =
        jobs.filter { it.status == JobStatus.QUEUED }.sortedWith(compareBy({ it.order }, { it.createdAt }))

    fun next(jobs: List<JobRecord>): JobRecord? = queued(jobs).firstOrNull()

    /** Order for a job added at the end of the queue. */
    fun nextOrder(jobs: List<JobRecord>): Long = (jobs.maxOfOrNull { it.order } ?: 0) + 1

    /**
     * Moves a queued job one place up (delta = -1) or down (+1). Returns the
     * jobs whose order changed (at most two), or an empty list.
     */
    fun move(jobs: List<JobRecord>, id: String, delta: Int): List<JobRecord> {
        val queue = queued(jobs)
        val index = queue.indexOfFirst { it.id == id }
        val target = index + delta
        if (index < 0 || target !in queue.indices) return emptyList()
        val a = queue[index]
        val b = queue[target]
        return listOf(a.copy(order = b.order), b.copy(order = a.order))
    }

    /**
     * After the process restarts no job can still be running: a job marked
     * RUNNING was stopped by Android. It can resume when its checkpoint exists.
     */
    fun recoverAfterRestart(job: JobRecord, hasCheckpoint: Boolean): JobRecord =
        if (job.status == JobStatus.UPLOADING) {
            // Processing is done and the files exist: only the upload resumes.
            job.copy(status = JobStatus.UPLOAD_INTERRUPTED, message = "The upload stopped. It continues where it stopped.")
        } else if (job.status != JobStatus.RUNNING) {
            job
        } else if (hasCheckpoint) {
            job.copy(status = JobStatus.INTERRUPTED, message = "The phone stopped Lectra. The work done so far is saved.")
        } else {
            job.copy(status = JobStatus.FAILED, message = "The phone stopped Lectra before any work was saved.")
        }

    /** Text filter of the Downloads screen. */
    fun matches(job: JobRecord, query: String): Boolean {
        val q = query.trim()
        return q.isEmpty() || job.title.contains(q, ignoreCase = true) || job.displayName.contains(q, ignoreCase = true)
    }
}
