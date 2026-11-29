package com.lectra.app.catalog

import com.lectra.app.acquisition.AcquisitionEligibility
import com.lectra.app.acquisition.Eligibility
import com.lectra.app.acquisition.InstitutionAccess
import com.lectra.app.model.Availability
import com.lectra.app.model.BlackboardCourse
import com.lectra.app.model.BlackboardRecording
import com.lectra.app.work.JobRecord
import com.lectra.app.work.JobStatus
import java.security.MessageDigest
import java.util.Properties

/**
 * What Lectra remembers about one Blackboard account's courses, on the phone
 * only (app-private storage, excluded from backups). Each account has its own
 * snapshot, so two accounts never share "known" or "new" recordings.
 */
data class CatalogSnapshot(
    val courses: List<BlackboardCourse> = emptyList(),
    val coursesRefreshedAt: Long? = null,
    /** Recordings per course ID, for the modules that were opened at least once. */
    val recordings: Map<String, List<BlackboardRecording>> = emptyMap(),
    val scannedAt: Map<String, Long> = emptyMap(),
    /** Every recording ID ever observed, with the time it was first seen. */
    val known: Map<String, Long> = emptyMap(),
    /** Recordings that appeared in a module after that module had already been scanned. */
    val newIds: Set<String> = emptySet(),
) {
    fun recordingCount(courseId: String): Int? = recordings[courseId]?.size
    fun newCount(courseId: String): Int = recordings[courseId].orEmpty().count { it.id in newIds }
    val lastRefreshedAt: Long? get() = (listOfNotNull(coursesRefreshedAt) + scannedAt.values).maxOrNull()
}

object NewRecordings {
    fun applyCourses(snapshot: CatalogSnapshot, courses: List<BlackboardCourse>, now: Long): CatalogSnapshot =
        snapshot.copy(courses = courses.distinctBy { it.id }, coursesRefreshedAt = now)

    /**
     * Records the recordings observed in one module. The first scan of a
     * module only learns its recordings; later scans mark unseen IDs as NEW.
     */
    fun applyScan(snapshot: CatalogSnapshot, courseId: String, observed: List<BlackboardRecording>, now: Long): CatalogSnapshot {
        val recordings = observed.distinctBy { it.id }
        if (recordings.isEmpty()) {
            // An empty read may be a page that did not render: never erase a known
            // list, and do not count it as a scan (otherwise the next real read
            // would mark every recording as NEW).
            return if (snapshot.recordings[courseId].isNullOrEmpty()) snapshot.copy(recordings = snapshot.recordings + (courseId to emptyList())) else snapshot
        }
        val scannedBefore = snapshot.scannedAt.containsKey(courseId)
        val unseen = recordings.map { it.id }.filter { it !in snapshot.known }
        return snapshot.copy(
            recordings = snapshot.recordings + (courseId to recordings),
            scannedAt = snapshot.scannedAt + (courseId to now),
            known = snapshot.known + unseen.associateWith { now },
            newIds = if (scannedBefore) snapshot.newIds + unseen else snapshot.newIds,
        )
    }

    fun markSeen(snapshot: CatalogSnapshot, ids: Collection<String>): CatalogSnapshot =
        snapshot.copy(newIds = snapshot.newIds - ids.toSet())
}

enum class RecordingStatus(val label: String) {
    NOT_PROCESSED("Not processed"),
    QUEUED("Queued"),
    PROCESSING("Processing"),
    COMPLETED("Completed"),
    FAILED("Failed"),

    /**
     * Collaborate's own flag (`canDownload`, the session setting *Allow recording
     * downloads*) is off: Collaborate does not offer its download. This is a
     * technical setting, not a statement of the institution's policy.
     */
    DOWNLOAD_NOT_ALLOWED("Download option off"),

    /** Collaborate allows the download; used when the acquisition feature is disabled. */
    DOWNLOAD_ALLOWED("Download offered"),

    /** The provider's flag could not be read: Lectra assumes nothing. */
    DOWNLOAD_UNAVAILABLE("Download unavailable"),

    /** Collaborate's option is off, but the institution allows downloading it for personal revision (Phase 7.6). */
    REVISION_ALLOWED("Allowed for revision"),

    /** The institution's authorization may apply; the module still has to be confirmed (partner caveat). */
    CONFIRM_PERMISSION("Confirm permission"),

    /** The recording's own title announces a restriction. */
    RESTRICTED("Restricted"),
}

object RecordingStatuses {
    /**
     * Status of a recording from Lectra's own jobs, then from what the
     * provider offers. NEW is shown separately ([CatalogSnapshot.newIds]).
     */
    fun of(
        recording: BlackboardRecording,
        jobs: List<JobRecord>,
        accountKey: String?,
        acquisitionSupported: Boolean = RecordingAccess.ACQUISITION_SUPPORTED,
        access: InstitutionAccess = InstitutionAccess.NONE,
    ): RecordingStatus {
        // Only this account's jobs count; an unidentified account has none.
        val job = jobs.filter { it.recordingId == recording.id && AccountKey.isKnown(accountKey) && it.accountKey == accountKey }
            .maxByOrNull { it.createdAt }
        return when (job?.status) {
            JobStatus.QUEUED, JobStatus.INTERRUPTED -> RecordingStatus.QUEUED
            JobStatus.RUNNING, JobStatus.UPLOADING, JobStatus.WAITING_FOR_WIFI,
            JobStatus.UPLOAD_INTERRUPTED, JobStatus.AUTH_REQUIRED -> RecordingStatus.PROCESSING
            JobStatus.COMPLETED -> RecordingStatus.COMPLETED
            JobStatus.FAILED, JobStatus.UPLOAD_FAILED -> RecordingStatus.FAILED
            JobStatus.CANCELLED, null ->
                // The provider's own download, or the institution's written authorization (Phase 7.6).
                when (AcquisitionEligibility.of(recording, access)) {
                    Eligibility.PROVIDER -> if (acquisitionSupported) RecordingStatus.NOT_PROCESSED else RecordingStatus.DOWNLOAD_ALLOWED
                    Eligibility.INSTITUTION, Eligibility.ACCEPT_CONDITIONS -> RecordingStatus.REVISION_ALLOWED
                    Eligibility.CONFIRM_MODULE -> RecordingStatus.CONFIRM_PERMISSION
                    Eligibility.RESTRICTED -> RecordingStatus.RESTRICTED
                    Eligibility.OFF -> RecordingStatus.DOWNLOAD_NOT_ALLOWED
                    Eligibility.UNKNOWN -> RecordingStatus.DOWNLOAD_UNAVAILABLE
                }
        }
    }

    fun canQueue(
        recording: BlackboardRecording,
        jobs: List<JobRecord>,
        accountKey: String?,
        acquisitionSupported: Boolean = RecordingAccess.ACQUISITION_SUPPORTED,
        access: InstitutionAccess = InstitutionAccess.NONE,
    ): Boolean = AccountKey.isKnown(accountKey) && acquisitionSupported &&
        // Confirmations (module, personal-use conditions) are given in New lecture before anything is queued.
        AcquisitionEligibility.of(recording, access).let { it.queueable || it.needsConfirmation } &&
        // A completed recording can be processed again after a confirmation in New lecture.
        of(recording, jobs, accountKey, acquisitionSupported, access) in setOf(
            RecordingStatus.NOT_PROCESSED, RecordingStatus.FAILED, RecordingStatus.COMPLETED,
            RecordingStatus.REVISION_ALLOWED, RecordingStatus.CONFIRM_PERMISSION,
        )
}

/**
 * Separates accounts without storing the identity (Blackboard user ID)
 * itself: a short SHA-256 of it. This is pseudonymous, not anonymous data, so
 * it stays in app-private storage like the rest of the catalog.
 */
object AccountKey {
    const val UNKNOWN = "unknown"

    fun isKnown(key: String?): Boolean = key != null && key != UNKNOWN

    /**
     * Catalog to start from when [newKey] is read. An unidentified account
     * starts empty and is never saved: it can never inherit or receive
     * another account's cache.
     */
    fun baseSnapshot(currentKey: String?, current: CatalogSnapshot, newKey: String, stored: () -> CatalogSnapshot): CatalogSnapshot = when {
        newKey == currentKey -> current
        !isKnown(newKey) -> CatalogSnapshot()
        else -> stored()
    }

    fun of(identity: String?): String {
        val normalized = identity?.trim()?.lowercase().orEmpty()
        if (normalized.isEmpty()) return UNKNOWN
        val digest = MessageDigest.getInstance("SHA-256").digest(normalized.toByteArray(Charsets.UTF_8))
        return digest.take(8).joinToString("") { "%02x".format(it) }
    }
}

/** Plain-text encoding of a [CatalogSnapshot] (java.util.Properties). */
object CatalogCodec {
    private const val VERSION = "1"

    fun encode(s: CatalogSnapshot): Properties = Properties().apply {
        this["version"] = VERSION
        s.coursesRefreshedAt?.let { this["coursesRefreshedAt"] = it.toString() }
        this["courses"] = s.courses.size.toString()
        s.courses.forEachIndexed { i, c ->
            this["course.$i.id"] = c.id
            this["course.$i.name"] = c.name
        }
        this["scanned"] = s.recordings.size.toString()
        s.recordings.entries.forEachIndexed { i, (courseId, list) ->
            this["scan.$i.course"] = courseId
            s.scannedAt[courseId]?.let { this["scan.$i.at"] = it.toString() }
            this["scan.$i.count"] = list.size.toString()
            list.forEachIndexed { j, r ->
                val k = "scan.$i.rec.$j"
                this["$k.id"] = r.id
                this["$k.courseName"] = r.courseName
                this["$k.title"] = r.title
                this["$k.date"] = r.date
                this["$k.duration"] = r.duration
                this["$k.captions"] = r.captions.name
                this["$k.download"] = r.authorizedDownload.name
                this["$k.sourcePath"] = r.sourcePath
            }
        }
        this["known"] = s.known.entries.joinToString(",") { "${it.key}:${it.value}" }
        this["new"] = s.newIds.joinToString(",")
    }

    fun decode(p: Properties): CatalogSnapshot? = runCatching {
        if (p.getProperty("version") != VERSION) return null
        val courses = (0 until p.getProperty("courses", "0").toInt()).map {
            BlackboardCourse(p.getProperty("course.$it.id")!!, p.getProperty("course.$it.name").orEmpty())
        }
        val recordings = mutableMapOf<String, List<BlackboardRecording>>()
        val scannedAt = mutableMapOf<String, Long>()
        repeat(p.getProperty("scanned", "0").toInt()) { i ->
            val courseId = p.getProperty("scan.$i.course")!!
            p.getProperty("scan.$i.at")?.let { scannedAt[courseId] = it.toLong() }
            recordings[courseId] = (0 until p.getProperty("scan.$i.count", "0").toInt()).map { j ->
                val k = "scan.$i.rec.$j"
                BlackboardRecording(
                    id = p.getProperty("$k.id")!!,
                    courseId = courseId,
                    courseName = p.getProperty("$k.courseName").orEmpty(),
                    title = p.getProperty("$k.title").orEmpty(),
                    date = p.getProperty("$k.date").orEmpty(),
                    duration = p.getProperty("$k.duration").orEmpty(),
                    captions = Availability.valueOf(p.getProperty("$k.captions", Availability.UNKNOWN.name)),
                    authorizedDownload = Availability.valueOf(p.getProperty("$k.download", Availability.UNKNOWN.name)),
                    sourcePath = p.getProperty("$k.sourcePath").orEmpty(),
                )
            }
        }
        val known = p.getProperty("known").orEmpty().split(',').filter { it.contains(':') }
            .associate { it.substringBefore(':') to it.substringAfter(':').toLong() }
        CatalogSnapshot(
            courses = courses,
            coursesRefreshedAt = p.getProperty("coursesRefreshedAt")?.toLong(),
            recordings = recordings,
            scannedAt = scannedAt,
            known = known,
            newIds = p.getProperty("new").orEmpty().split(',').filter { it.isNotBlank() }.toSet(),
        )
    }.getOrNull()
}
