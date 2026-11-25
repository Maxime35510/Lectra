package com.lectra.app.ui.media

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.core.net.toUri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.lectra.app.media.JobCheckpoint
import com.lectra.app.media.MediaCapabilities
import com.lectra.app.media.MediaException
import com.lectra.app.media.MediaJobSpec
import com.lectra.app.media.MediaOutput
import com.lectra.app.media.MediaPipeline
import com.lectra.app.media.MediaProbe
import com.lectra.app.media.MediaProbeResult
import com.lectra.app.media.OutputAvailability
import com.lectra.app.media.StoragePlanner
import com.lectra.app.model.OutputSelection
import com.lectra.app.model.OutputType
import com.lectra.app.model.toggle
import com.lectra.app.settings.DataStorePreferencesStore
import com.lectra.app.settings.UserPreferences
import com.lectra.app.transcription.DevicePolicy
import com.lectra.app.transcription.ModelManager
import com.lectra.app.transcription.TranscriptionSpec
import com.lectra.app.transcription.WhisperModels
import com.lectra.app.work.JobOutcome
import com.lectra.app.work.JobState
import com.lectra.app.work.ProcessingJobs
import com.lectra.app.work.ProcessingRequest
import com.lectra.app.work.ProcessingService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

data class MediaUiState(
    val probing: Boolean = false,
    val probe: MediaProbeResult? = null,
    val availability: Map<MediaOutput, OutputAvailability> = emptyMap(),
    /** The user's remembered choice (the same three checkboxes as the main screen). */
    val outputs: OutputSelection = OutputSelection.DEFAULT,
    val freeBytes: Long = 0,
    val error: String? = null,
    val modelInstalled: Boolean = false,
    val modelSizeBytes: Long = 0,
    /** A job Android interrupted, which can resume from its checkpoint. */
    val resumable: JobCheckpoint? = null,
) {
    /** Outputs that will actually be produced for this file. */
    val selected: Set<MediaOutput>
        get() = listOfNotNull(
            MediaOutput.VIDEO_MP4.takeIf { outputs.video },
            MediaOutput.AUDIO_M4A.takeIf { outputs.audio },
            MediaOutput.TRANSCRIPT_TXT.takeIf { outputs.transcript },
        ).filter { availability[it] == OutputAvailability.Available }.toSet()

    val requiredBytes: Long
        get() = probe?.let { StoragePlanner.peakEstimate(it, selected) } ?: 0
    val enoughSpace: Boolean get() = StoragePlanner.hasEnoughSpace(requiredBytes, freeBytes)
    val needsModelDownload: Boolean get() = MediaOutput.TRANSCRIPT_TXT in selected && !modelInstalled
    val canStart: Boolean get() = probe != null && selected.isNotEmpty() && !probing && enoughSpace
}

/**
 * Prepares a job from a local file and hands it to [ProcessingService]. The
 * job itself runs in the service; this ViewModel only observes [ProcessingJobs].
 */
class MediaViewModel(application: Application) : AndroidViewModel(application) {
    private val pipeline = MediaPipeline(application)
    private val models = ModelManager(application)
    private val preferences = DataStorePreferencesStore(application)
    private val _state = MutableStateFlow(MediaUiState())
    val state: StateFlow<MediaUiState> = _state.asStateFlow()
    val job: StateFlow<JobState> = ProcessingJobs.state
    private var sourceUri: Uri? = null
    private var savedPreferences = UserPreferences()

    init {
        viewModelScope.launch {
            savedPreferences = preferences.preferences.first()
            _state.update { it.copy(outputs = savedPreferences.outputs) }
            refreshDevice()
            if (!ProcessingJobs.state.value.running) {
                val resumable = withContext(Dispatchers.IO) {
                    pipeline.deleteUnresumableWork()
                    pipeline.resumableJobs().firstOrNull()
                }
                _state.update { it.copy(resumable = resumable) }
            }
        }
    }

    fun refreshDevice() {
        viewModelScope.launch {
            val model = WhisperModels.byId(DevicePolicy.DEFAULT_MODEL_ID)!!
            val (installed, free) = withContext(Dispatchers.IO) { models.isInstalled(model) to pipeline.freeBytes() }
            _state.update { it.copy(modelInstalled = installed, modelSizeBytes = model.sizeBytes, freeBytes = free) }
        }
    }

    fun onFileChosen(uri: Uri) {
        if (ProcessingJobs.state.value.running) return
        sourceUri = uri
        // Lets the background service (and a later resume) read the file
        // after this screen is gone.
        runCatching {
            getApplication<Application>().contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        _state.update { it.copy(probing = true, probe = null, error = null) }
        viewModelScope.launch {
            try {
                val probe = withContext(Dispatchers.IO) { MediaProbe.probe(getApplication(), uri) }
                val availability = MediaOutput.entries.associateWith { MediaCapabilities.availability(probe, it) }
                _state.update { it.copy(probing = false, probe = probe, availability = availability) }
                refreshDevice()
            } catch (e: MediaException) {
                _state.update { it.copy(probing = false, error = e.message) }
            } catch (e: SecurityException) {
                _state.update { it.copy(probing = false, error = "Lectra is not allowed to read this file.") }
            } catch (e: Exception) {
                _state.update { it.copy(probing = false, error = "The file could not be read (${e.javaClass.simpleName}).") }
            }
        }
    }

    fun toggle(type: OutputType) {
        if (ProcessingJobs.state.value.running) return
        _state.update { it.copy(outputs = it.outputs.toggle(type)) }
        savedPreferences = savedPreferences.copy(outputs = _state.value.outputs)
        val toSave = savedPreferences
        viewModelScope.launch { preferences.save(toSave) }
    }

    /** Starts processing in the background. [allowModelDownload] follows the user's confirmation. */
    fun start(allowModelDownload: Boolean): Boolean {
        val s = _state.value
        val probe = s.probe ?: return false
        val uri = sourceUri ?: return false
        if (!s.canStart || (s.needsModelDownload && !allowModelDownload)) return false
        val transcribe = MediaOutput.TRANSCRIPT_TXT in s.selected
        val spec = MediaJobSpec(
            id = UUID.randomUUID().toString(),
            sourceUri = uri.toString(),
            displayName = probe.displayName,
            outputs = s.selected,
            transcription = if (transcribe) {
                TranscriptionSpec(DevicePolicy.DEFAULT_MODEL_ID, DevicePolicy.LANGUAGE, TranscriptionSpec.DEFAULT_PROMPT, DevicePolicy.threads())
            } else {
                null
            },
        )
        val request = ProcessingRequest(
            spec = spec,
            title = titleOf(probe.displayName),
            probe = probe,
            durationUs = probe.durationUs,
            allowModelDownload = allowModelDownload,
        )
        return ProcessingService.start(getApplication(), request)
    }

    fun cancel() = ProcessingService.cancel(getApplication())

    /** Resumes an interrupted job from its checkpoint. */
    fun resume(allowModelDownload: Boolean) {
        val checkpoint = _state.value.resumable ?: return
        viewModelScope.launch {
            val probe = withContext(Dispatchers.IO) {
                runCatching { MediaProbe.probe(getApplication(), checkpoint.sourceUri.toUri()) }.getOrNull()
            }
            val spec = MediaJobSpec(
                id = checkpoint.jobId,
                sourceUri = checkpoint.sourceUri,
                displayName = checkpoint.displayName,
                outputs = checkpoint.outputs,
                transcription = checkpoint.modelId?.let {
                    TranscriptionSpec(it, DevicePolicy.LANGUAGE, TranscriptionSpec.DEFAULT_PROMPT, DevicePolicy.threads())
                },
            )
            val started = ProcessingService.start(
                getApplication(),
                ProcessingRequest(spec, checkpoint.title, probe, checkpoint.durationUs, allowModelDownload, resume = checkpoint),
            )
            if (started) _state.update { it.copy(resumable = null) }
        }
    }

    /** Saves the text transcribed before the interruption and forgets the job. */
    fun savePartialOfInterrupted() {
        val checkpoint = _state.value.resumable ?: return
        viewModelScope.launch {
            val partial = pipeline.savePartialAndDiscard(checkpoint)
            _state.update { it.copy(resumable = null) }
            ProcessingJobs.update {
                JobState(
                    title = checkpoint.title, outcome = JobOutcome.CANCELLED,
                    message = if (partial == null) "Nothing had been transcribed yet." else null,
                    results = listOfNotNull(partial),
                )
            }
        }
    }

    fun discardInterrupted() {
        val checkpoint = _state.value.resumable ?: return
        viewModelScope.launch {
            withContext(Dispatchers.IO) { pipeline.discard(checkpoint.jobId) }
            _state.update { it.copy(resumable = null) }
        }
    }

    fun deleteResults() {
        val s = job.value
        if (s.running || s.results.isEmpty()) return
        viewModelScope.launch {
            withContext(Dispatchers.IO) { pipeline.deleteOutputs(s.results) }
            ProcessingJobs.dismiss()
            refreshDevice()
        }
    }

    private fun titleOf(displayName: String) = displayName.substringBeforeLast('.').ifBlank { displayName }
}
