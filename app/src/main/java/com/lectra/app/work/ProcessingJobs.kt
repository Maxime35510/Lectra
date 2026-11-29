package com.lectra.app.work

import com.lectra.app.media.MediaOutputFile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class JobStage(val label: String) {
    STARTING("Starting"),
    DOWNLOADING_RECORDING("Downloading from Blackboard"),
    DOWNLOADING_MODEL("Downloading speech model"),
    PREPARING_AUDIO("Preparing audio"),
    COPYING_MEDIA("Saving video and audio"),
    TRANSCRIBING("Transcribing"),
    UPLOADING("Uploading to Google Drive"),
    SAVING("Saving results"),
}

enum class JobOutcome { COMPLETED, CANCELLED, INTERRUPTED, FAILED }

/** Live progress of the job the service is running. Shared by the service, the screens and the notification. */
data class JobState(
    val jobId: String? = null,
    val title: String = "",
    val running: Boolean = false,
    val stage: JobStage? = null,
    /** 0..1 progress of the current stage. */
    val stageProgress: Float = 0f,
    /** 0..1 progress of the whole job. */
    val overallProgress: Float = 0f,
    val audioDoneMs: Long = 0,
    val audioTotalMs: Long = 0,
    /** Wall-clock time the job started (kept across resumes). */
    val startedAtMs: Long = 0,
    /** Remaining time of the current stage; null while it is being calculated. */
    val stageRemainingMs: Long? = null,
    /** Remaining time of the whole job; null when it cannot be estimated reliably. */
    val totalRemainingMs: Long? = null,
    /** Other jobs waiting in the queue. */
    val queuedAfter: Int = 0,
    /** Upload stage: bytes Drive confirmed, and the total of the job's files. */
    val bytesDone: Long = 0,
    val bytesTotal: Long = 0,
    /** Set when every requested file is saved, Drive included. */
    val driveReady: Boolean = false,
    /** The transcript is verified on Drive (its phone copy may have been deleted). */
    val transcriptOnDrive: Boolean = false,
    val driveFolderLink: String? = null,
    /** Status of a failed or paused upload, for the notification. */
    val uploadStatus: JobStatus? = null,
    val liveLines: List<String> = emptyList(),
    val outcome: JobOutcome? = null,
    val message: String? = null,
    val results: List<MediaOutputFile> = emptyList(),
)

/**
 * Process-wide live state. It does not depend on any screen or ViewModel, so a
 * job keeps running and reporting while Lectra is closed or the phone locked.
 * The queue itself is persistent ([JobRepository]); this only mirrors the job
 * running now.
 */
object ProcessingJobs {
    private val _state = MutableStateFlow(JobState())
    val state: StateFlow<JobState> = _state.asStateFlow()

    private val _waitingForCharger = MutableStateFlow(false)

    /** The queue is paused because "Process while charging only" is on and the phone is not charging. */
    val waitingForCharger: StateFlow<Boolean> = _waitingForCharger.asStateFlow()

    internal fun update(transform: (JobState) -> JobState) = _state.update(transform)

    internal fun setWaitingForCharger(waiting: Boolean) {
        _waitingForCharger.value = waiting
    }
}
