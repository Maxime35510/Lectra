package com.lectra.app.work

import com.lectra.app.media.JobCheckpoint
import com.lectra.app.media.MediaJobSpec
import com.lectra.app.media.MediaOutputFile
import com.lectra.app.media.MediaProbeResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class JobStage { STARTING, DOWNLOADING_MODEL, PREPARING_AUDIO, COPYING_MEDIA, TRANSCRIBING, SAVING }

enum class JobOutcome { COMPLETED, CANCELLED, INTERRUPTED, FAILED }

/** What one job is doing. Shared by the service, the screens and the notifications. */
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
    val liveLines: List<String> = emptyList(),
    val outcome: JobOutcome? = null,
    val message: String? = null,
    val results: List<MediaOutputFile> = emptyList(),
    val transcriptPreview: String? = null,
)

/** A job handed from the screen to [ProcessingService]. */
data class ProcessingRequest(
    val spec: MediaJobSpec,
    val title: String,
    val probe: MediaProbeResult?,
    val durationUs: Long,
    /** The user agreed to download the speech model if it is missing. */
    val allowModelDownload: Boolean,
    val resume: JobCheckpoint? = null,
)

/**
 * Process-wide job state. It does not depend on any screen or ViewModel, so a
 * job keeps running and reporting while Lectra is closed or the phone locked.
 * One job runs at a time (a queue is a later phase).
 */
object ProcessingJobs {
    private val _state = MutableStateFlow(JobState())
    val state: StateFlow<JobState> = _state.asStateFlow()

    @Volatile
    private var pending: ProcessingRequest? = null

    /** Returns false if a job is already running. */
    @Synchronized
    fun submit(request: ProcessingRequest): Boolean {
        if (_state.value.running || pending != null) return false
        pending = request
        _state.value = JobState(jobId = request.spec.id, title = request.title, running = true, stage = JobStage.STARTING)
        return true
    }

    @Synchronized
    internal fun takePending(): ProcessingRequest? = pending.also { pending = null }

    internal fun update(transform: (JobState) -> JobState) = _state.update(transform)

    /** Clears a finished job from the screen (results stay in Downloads/Lectra). */
    fun dismiss() {
        _state.update { if (it.running) it else JobState() }
    }
}
