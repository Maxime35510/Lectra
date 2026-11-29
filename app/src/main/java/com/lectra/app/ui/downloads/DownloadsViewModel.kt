package com.lectra.app.ui.downloads

import android.app.Application
import android.content.Intent
import androidx.core.net.toUri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.lectra.app.media.MediaPipeline
import com.lectra.app.media.MediaProbe
import com.lectra.app.settings.DataStorePreferencesStore
import com.lectra.app.storage.OutputFolder
import com.lectra.app.work.JobOutputRef
import com.lectra.app.work.JobQueue
import com.lectra.app.work.JobRecord
import com.lectra.app.work.JobRepository
import com.lectra.app.work.SourceKind
import com.lectra.app.storage.SharedImports
import com.lectra.app.work.JobState
import com.lectra.app.work.JobStatus
import com.lectra.app.work.ProcessingJobs
import com.lectra.app.work.ProcessingService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class DownloadsUiState(
    val loaded: Boolean = false,
    val jobs: List<JobRecord> = emptyList(),
    val query: String = "",
    val message: String? = null,
) {
    private val matching: List<JobRecord> get() = jobs.filter { JobQueue.matches(it, query) }

    /** Running and interrupted jobs. */
    val inProgress: List<JobRecord>
        get() = matching.filter { it.status.isActive && it.status != JobStatus.QUEUED }
            .sortedBy { if (it.status == JobStatus.RUNNING || it.status == JobStatus.UPLOADING) 0 else 1 }

    /** Queued jobs in the order they will run. */
    val queue: List<JobRecord> get() = JobQueue.queued(matching)

    /** Finished jobs, newest first. */
    val history: List<JobRecord>
        get() = matching.filter { !it.status.isActive }.sortedByDescending { it.finishedAt ?: it.createdAt }

    val queuedIds: List<String> get() = JobQueue.queued(jobs).map { it.id }
}

/** Queue and history actions. Processing itself stays in [ProcessingService]. */
class DownloadsViewModel(application: Application) : AndroidViewModel(application) {
    private val pipeline = MediaPipeline(application)
    private val preferences = DataStorePreferencesStore(application)
    private val _state = MutableStateFlow(DownloadsUiState())
    val state: StateFlow<DownloadsUiState> = _state.asStateFlow()
    val live: StateFlow<JobState> = ProcessingJobs.state
    val waitingForCharger: StateFlow<Boolean> = ProcessingJobs.waitingForCharger

    init {
        viewModelScope.launch {
            JobRepository.get(application).jobs.collect { jobs -> _state.update { it.copy(loaded = true, jobs = jobs) } }
        }
    }

    private suspend fun repository() = JobRepository.get(getApplication())

    fun setQuery(query: String) = _state.update { it.copy(query = query.take(100)) }
    fun dismissMessage() = _state.update { it.copy(message = null) }

    fun cancel(job: JobRecord) {
        viewModelScope.launch {
            when (job.status) {
                JobStatus.RUNNING -> ProcessingService.cancel(getApplication(), job.id)
                JobStatus.QUEUED -> {
                    repository().update(job.id) { it.copy(status = JobStatus.CANCELLED, finishedAt = System.currentTimeMillis()) }
                    // A recording not downloaded yet may have a partial file: cancelling cleans it up.
                    releaseSource(job, deletePrivateCopy = job.awaitingAcquisition)
                }
                else -> Unit
            }
        }
    }

    fun move(job: JobRecord, delta: Int) {
        viewModelScope.launch { repository().move(job.id, delta) }
    }

    /** Continues an interrupted job from its checkpoint, before the other queued jobs. */
    fun resume(job: JobRecord) {
        viewModelScope.launch {
            val repo = repository()
            val first = (JobQueue.queued(repo.jobs.value).minOfOrNull { it.order } ?: 0) - 1
            // "Elapsed" restarts: the time the job spent interrupted is not processing time.
            repo.update(job.id) { it.copy(status = JobStatus.QUEUED, order = first, message = null, startedAt = null) }
            ProcessingService.startQueue(getApplication())
        }
    }

    /** Runs a failed (or cancelled) job again from the start. */
    fun retry(job: JobRecord) {
        viewModelScope.launch {
            val readable = job.awaitingAcquisition || withContext(Dispatchers.IO) {
                if (job.sourceKind == SourceKind.SUBTITLES) {
                    runCatching { getApplication<Application>().contentResolver.openInputStream(job.sourceUri.toUri())?.close() != null }.getOrDefault(false)
                } else {
                    runCatching { MediaProbe.probe(getApplication(), job.sourceUri.toUri()) }.isSuccess
                }
            }
            if (!readable) {
                _state.update { it.copy(message = "The original file is no longer available. Import it again from Home.") }
                return@launch
            }
            // An explicit retry may use the current folder if the job's folder is gone.
            val folderOk = job.folderUri == null ||
                withContext(Dispatchers.IO) { OutputFolder.state(getApplication(), job.folderUri) } == OutputFolder.State.OK
            val folder = if (folderOk) job.folderUri else preferences.preferences.first().folderUri
            val repo = repository()
            repo.update(job.id) {
                it.copy(
                    status = JobStatus.QUEUED, order = repo.jobs.value.maxOf { j -> j.order } + 1, folderUri = folder,
                    allowModelDownload = true, startedAt = null, finishedAt = null, message = null,
                )
            }
            ProcessingService.startQueue(getApplication())
        }
    }

    /** Uploads again without processing the media again (files are on the phone). */
    fun retryUpload(job: JobRecord) {
        viewModelScope.launch {
            val repo = repository()
            val first = (JobQueue.queued(repo.jobs.value).minOfOrNull { it.order } ?: 0) - 1
            repo.update(job.id) { it.copy(status = JobStatus.QUEUED, order = first, message = null, finishedAt = null) }
            ProcessingService.startQueue(getApplication())
        }
    }

    /** Jobs waiting for Wi-Fi start again once the phone is on an unmetered network. */
    fun onUnmeteredNetwork() {
        viewModelScope.launch {
            val repo = repository()
            val waiting = repo.jobs.value.filter { it.status == JobStatus.WAITING_FOR_WIFI }
            if (waiting.isEmpty()) return@launch
            waiting.forEach { job -> repo.update(job.id) { it.copy(status = JobStatus.QUEUED, message = null) } }
            ProcessingService.startQueue(getApplication())
        }
    }

    /** "Process while charging only" is on: run the queue now anyway, once. */
    fun startNow() = ProcessingService.startQueue(getApplication(), ignoreCharging = true)

    /** Starts the queue when the phone is plugged in while Lectra is open. */
    fun onChargerConnected() {
        if (waitingForCharger.value && JobQueue.next(_state.value.jobs) != null) ProcessingService.startQueue(getApplication())
    }

    /** Publishes the text of an interrupted job and closes it. */
    fun savePartial(job: JobRecord) {
        viewModelScope.launch {
            val checkpoint = withContext(Dispatchers.IO) { pipeline.checkpoint(job.id) }
            val partial = checkpoint?.let { pipeline.savePartialAndDiscard(it, job.folderUri) }
            repository().update(job.id) {
                it.copy(
                    status = JobStatus.CANCELLED, finishedAt = System.currentTimeMillis(),
                    message = if (partial == null) "Nothing had been transcribed yet." else "The text transcribed so far was saved.",
                    results = listOfNotNull(partial?.contentUri?.let { uri -> JobOutputRef(partial.output, partial.fileName, partial.sizeBytes, uri, true) }),
                )
            }
            releaseSource(job)
        }
    }

    /** Deletes the job's output files (never the imported original), then its history entry. */
    fun deleteFilesAndHistory(job: JobRecord) {
        if (job.status == JobStatus.RUNNING) return
        viewModelScope.launch {
            withContext(Dispatchers.IO) { job.results.forEach { OutputFolder.delete(getApplication(), it.contentUri.toUri()) } }
            removeFromHistory(job)
        }
    }

    /** Removes the entry from the history. Output files are kept; an interrupted job's work is discarded. */
    fun removeFromHistory(job: JobRecord) {
        if (job.status == JobStatus.RUNNING) return
        viewModelScope.launch {
            withContext(Dispatchers.IO) { if (pipeline.hasCheckpoint(job.id)) pipeline.discard(job.id) }
            releaseSource(job, deletePrivateCopy = true)
            repository().remove(job.id)
        }
    }

    private fun releaseSource(job: JobRecord, deletePrivateCopy: Boolean = false) {
        // A shared file's private copy stays while the job can still be retried.
        if (deletePrivateCopy && job.privateSource) runCatching { SharedImports.delete(getApplication(), job.sourceUri) }
        runCatching {
            getApplication<Application>().contentResolver.releasePersistableUriPermission(job.sourceUri.toUri(), Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}
