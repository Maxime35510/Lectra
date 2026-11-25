package com.lectra.app.ui.media

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.lectra.app.media.MediaCapabilities
import com.lectra.app.media.MediaException
import com.lectra.app.media.MediaJobSpec
import com.lectra.app.media.MediaOutput
import com.lectra.app.media.MediaOutputFile
import com.lectra.app.media.MediaPipeline
import com.lectra.app.media.MediaProbe
import com.lectra.app.media.MediaProbeResult
import com.lectra.app.media.MediaProgress
import com.lectra.app.media.OutputAvailability
import com.lectra.app.media.StoragePlanner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

data class MediaUiState(
    val probing: Boolean = false,
    val probe: MediaProbeResult? = null,
    val availability: Map<MediaOutput, OutputAvailability> = emptyMap(),
    val selected: Set<MediaOutput> = emptySet(),
    val requiredBytes: Long = 0,
    val freeBytes: Long = 0,
    val running: Boolean = false,
    val progress: MediaProgress? = null,
    val jobId: String? = null,
    val results: List<MediaOutputFile> = emptyList(),
    val error: String? = null,
    val cancelled: Boolean = false,
) {
    val enoughSpace: Boolean get() = StoragePlanner.hasEnoughSpace(requiredBytes, freeBytes)
    val canStart: Boolean get() = probe != null && selected.isNotEmpty() && !running && !probing && enoughSpace
}

/** Holds one local-media job at a time. Processing runs off the main thread. */
class MediaViewModel(application: Application) : AndroidViewModel(application) {
    private val pipeline = MediaPipeline(application)
    private val _state = MutableStateFlow(MediaUiState())
    val state: StateFlow<MediaUiState> = _state.asStateFlow()
    private var sourceUri: Uri? = null
    private var job: Job? = null

    init {
        viewModelScope.launch(Dispatchers.IO) { pipeline.deleteStaleWork() }
    }

    fun onFileChosen(uri: Uri) {
        if (_state.value.running) return
        sourceUri = uri
        _state.value = MediaUiState(probing = true)
        viewModelScope.launch {
            try {
                val probe = withContext(Dispatchers.IO) { MediaProbe.probe(getApplication(), uri) }
                val availability = MediaOutput.entries.associateWith { MediaCapabilities.availability(probe, it) }
                val defaults = setOf(MediaOutput.AUDIO_M4A, MediaOutput.WHISPER_WAV)
                    .filter { availability[it] == OutputAvailability.Available }.toSet()
                val free = withContext(Dispatchers.IO) { pipeline.freeBytes() }
                _state.value = MediaUiState(
                    probe = probe,
                    availability = availability,
                    selected = defaults,
                    requiredBytes = StoragePlanner.peakEstimate(probe, defaults),
                    freeBytes = free,
                )
            } catch (e: MediaException) {
                _state.value = MediaUiState(error = e.message)
            } catch (e: SecurityException) {
                _state.value = MediaUiState(error = "Lectra is not allowed to read this file.")
            } catch (e: Exception) {
                _state.value = MediaUiState(error = "The file could not be read (${e.javaClass.simpleName}).")
            }
        }
    }

    fun toggle(output: MediaOutput) {
        _state.update { s ->
            val probe = s.probe ?: return@update s
            if (s.running || s.availability[output] != OutputAvailability.Available) return@update s
            val selected = if (output in s.selected) s.selected - output else s.selected + output
            s.copy(selected = selected, requiredBytes = StoragePlanner.peakEstimate(probe, selected), results = emptyList(), cancelled = false)
        }
    }

    fun start() {
        val s = _state.value
        val probe = s.probe ?: return
        val uri = sourceUri ?: return
        if (!s.canStart) return
        val spec = MediaJobSpec(
            id = UUID.randomUUID().toString(),
            sourceUri = uri.toString(),
            displayName = probe.displayName,
            outputs = s.selected,
        )
        _state.update { it.copy(running = true, progress = null, error = null, cancelled = false, results = emptyList(), jobId = spec.id) }
        job = viewModelScope.launch {
            try {
                val results = pipeline.run(spec, probe) { p -> _state.update { it.copy(progress = p) } }
                _state.update { it.copy(running = false, results = results, freeBytes = pipeline.freeBytes()) }
            } catch (e: CancellationException) {
                _state.update { it.copy(running = false, progress = null, cancelled = true, jobId = null) }
                throw e
            } catch (e: MediaException) {
                _state.update { it.copy(running = false, progress = null, error = e.message, jobId = null) }
            } catch (e: Exception) {
                _state.update { it.copy(running = false, progress = null, error = "Processing failed (${e.javaClass.simpleName}).", jobId = null) }
            }
        }
    }

    fun cancel() {
        job?.cancel()
    }

    fun deleteResults() {
        val s = _state.value
        if (s.running || s.results.isEmpty()) return
        viewModelScope.launch {
            val free = withContext(Dispatchers.IO) {
                pipeline.deleteOutputs(s.results)
                pipeline.freeBytes()
            }
            _state.update { it.copy(results = emptyList(), jobId = null, freeBytes = free) }
        }
    }
}
