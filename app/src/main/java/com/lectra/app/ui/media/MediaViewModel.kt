package com.lectra.app.ui.media

import android.app.Application
import android.net.Uri
import androidx.core.net.toUri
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
import com.lectra.app.transcription.ModelException
import com.lectra.app.transcription.ModelManager
import com.lectra.app.transcription.TranscriptFormat
import com.lectra.app.transcription.TranscriptionSpec
import com.lectra.app.transcription.WhisperModel
import com.lectra.app.transcription.WhisperModels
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
    /** Most recent transcript lines while a transcription runs. */
    val liveLines: List<String> = emptyList(),
    /** Beginning of the finished (or partial) transcript, for the preview. */
    val transcriptPreview: String? = null,
) {
    val enoughSpace: Boolean get() = StoragePlanner.hasEnoughSpace(requiredBytes, freeBytes)
    val canStart: Boolean get() = probe != null && selected.isNotEmpty() && !running && !probing && enoughSpace
    val transcriptResult: MediaOutputFile? get() = results.firstOrNull { it.output == MediaOutput.TRANSCRIPT_TXT }
}

data class ModelStatus(
    val model: WhisperModel,
    val installed: Boolean,
    val downloadedBytes: Long = 0,
    val downloading: Boolean = false,
)

data class TranscriptionUiState(
    val models: List<ModelStatus> = emptyList(),
    val selectedModelId: String = DEFAULT_MODEL_ID,
    val language: String = "en",
    val prompt: String = TranscriptionSpec.DEFAULT_PROMPT,
    val threads: Int = DEFAULT_THREADS,
    val modelError: String? = null,
) {
    val selected: ModelStatus? get() = models.firstOrNull { it.model.id == selectedModelId }
    val ready: Boolean get() = selected?.installed == true && models.none { it.downloading }

    companion object {
        const val DEFAULT_MODEL_ID = "base.en-q5_1"
        const val DEFAULT_THREADS = 4
        val THREAD_CHOICES = listOf(2, 4, 6, 8)
    }
}

/** Holds one local-media job at a time. Processing runs off the main thread. */
class MediaViewModel(application: Application) : AndroidViewModel(application) {
    private val pipeline = MediaPipeline(application)
    private val modelManager = ModelManager(application)
    private val _state = MutableStateFlow(MediaUiState())
    val state: StateFlow<MediaUiState> = _state.asStateFlow()
    private val _transcription = MutableStateFlow(TranscriptionUiState())
    val transcription: StateFlow<TranscriptionUiState> = _transcription.asStateFlow()
    private var sourceUri: Uri? = null
    private var job: Job? = null
    private var downloadJob: Job? = null

    init {
        viewModelScope.launch(Dispatchers.IO) {
            pipeline.deleteStaleWork()
            refreshModels()
        }
    }

    fun onFileChosen(uri: Uri) {
        if (_state.value.running) return
        sourceUri = uri
        _state.value = MediaUiState(probing = true)
        viewModelScope.launch {
            try {
                val probe = withContext(Dispatchers.IO) { MediaProbe.probe(getApplication(), uri) }
                val availability = MediaOutput.entries.associateWith { MediaCapabilities.availability(probe, it) }
                // Phase 5 default: a transcript only. The 16 kHz WAV stays temporary.
                val defaults = setOf(MediaOutput.TRANSCRIPT_TXT)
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
        val t = _transcription.value
        val probe = s.probe ?: return
        val uri = sourceUri ?: return
        if (!s.canStart) return
        val transcribe = MediaOutput.TRANSCRIPT_TXT in s.selected
        if (transcribe && !t.ready) return
        val spec = MediaJobSpec(
            id = UUID.randomUUID().toString(),
            sourceUri = uri.toString(),
            displayName = probe.displayName,
            outputs = s.selected,
            transcription = if (transcribe) {
                TranscriptionSpec(t.selectedModelId, t.language, t.prompt, t.threads)
            } else {
                null
            },
        )
        _state.update {
            it.copy(
                running = true, progress = null, error = null, cancelled = false, results = emptyList(),
                jobId = spec.id, liveLines = emptyList(), transcriptPreview = null,
            )
        }
        job = viewModelScope.launch {
            try {
                val results = pipeline.run(
                    spec, probe,
                    onProgress = { p -> _state.update { it.copy(progress = p) } },
                    onTranscriptSegment = { segment ->
                        _state.update { it.copy(liveLines = (it.liveLines + TranscriptFormat.line(segment)).takeLast(LIVE_LINES)) }
                    },
                )
                val preview = results.firstOrNull { it.output == MediaOutput.TRANSCRIPT_TXT }?.let { loadPreview(it) }
                _state.update { it.copy(running = false, results = results, transcriptPreview = preview, freeBytes = pipeline.freeBytes()) }
            } catch (e: CancellationException) {
                keepPartial(cancelled = true, error = null)
                throw e
            } catch (e: MediaException) {
                keepPartial(cancelled = false, error = e.message)
            } catch (e: Exception) {
                keepPartial(cancelled = false, error = "Processing failed (${e.javaClass.simpleName}).")
            }
        }
    }

    private fun keepPartial(cancelled: Boolean, error: String?) {
        val partial = pipeline.lastPartialTranscript
        _state.update {
            it.copy(
                running = false, progress = null, cancelled = cancelled, error = error,
                results = listOfNotNull(partial), jobId = null,
            )
        }
        if (partial != null) {
            viewModelScope.launch {
                val preview = loadPreview(partial)
                _state.update { it.copy(transcriptPreview = preview) }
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
            _state.update { it.copy(results = emptyList(), jobId = null, freeBytes = free, transcriptPreview = null) }
        }
    }

    // --- Whisper models and options ---

    fun selectModel(id: String) {
        val model = WhisperModels.byId(id) ?: return
        _transcription.update {
            it.copy(selectedModelId = id, language = if (model.englishOnly) "en" else it.language, modelError = null)
        }
    }

    fun setLanguage(language: String) {
        _transcription.update { t ->
            if (t.selected?.model?.englishOnly == true) t else t.copy(language = TranscriptionSpec.languageFor(t.selected!!.model, language))
        }
    }

    fun setPrompt(prompt: String) {
        _transcription.update { it.copy(prompt = prompt.take(TranscriptionSpec.MAX_PROMPT_LENGTH)) }
    }

    fun setThreads(threads: Int) {
        if (threads in TranscriptionUiState.THREAD_CHOICES) _transcription.update { it.copy(threads = threads) }
    }

    fun downloadModel(id: String) {
        val model = WhisperModels.byId(id) ?: return
        if (downloadJob?.isActive == true || _state.value.running) return
        setDownloading(id, true)
        downloadJob = viewModelScope.launch {
            try {
                modelManager.download(model) { done, _ ->
                    _transcription.update { t ->
                        t.copy(models = t.models.map { if (it.model.id == id) it.copy(downloadedBytes = done) else it })
                    }
                }
                _transcription.update { it.copy(modelError = null) }
            } catch (e: ModelException) {
                _transcription.update { it.copy(modelError = e.message) }
            } catch (e: CancellationException) {
                _transcription.update { it.copy(modelError = "Download paused. It will resume where it stopped.") }
                throw e
            } catch (e: Exception) {
                _transcription.update { it.copy(modelError = "Download failed (${e.javaClass.simpleName}).") }
            } finally {
                withContext(kotlinx.coroutines.NonCancellable) { refreshModels() }
            }
        }
    }

    fun cancelDownload() {
        downloadJob?.cancel()
    }

    fun deleteModel(id: String) {
        val model = WhisperModels.byId(id) ?: return
        if (_state.value.running || downloadJob?.isActive == true) return
        viewModelScope.launch {
            withContext(Dispatchers.IO) { modelManager.delete(model) }
            refreshModels()
        }
    }

    private suspend fun refreshModels() {
        val statuses = withContext(Dispatchers.IO) {
            WhisperModels.all.map { ModelStatus(it, modelManager.isInstalled(it), modelManager.partialBytes(it)) }
        }
        _transcription.update { it.copy(models = statuses) }
    }

    private fun setDownloading(id: String, downloading: Boolean) {
        _transcription.update { t ->
            t.copy(models = t.models.map { if (it.model.id == id) it.copy(downloading = downloading) else it }, modelError = null)
        }
    }

    private suspend fun loadPreview(file: MediaOutputFile): String? = withContext(Dispatchers.IO) {
        val uri = file.contentUri?.toUri() ?: return@withContext null
        runCatching {
            getApplication<Application>().contentResolver.openInputStream(uri)?.use { input ->
                val bytes = input.readNBytesCompat(PREVIEW_BYTES)
                String(bytes, Charsets.UTF_8)
            }
        }.getOrNull()
    }

    private fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (out.size() < limit) {
            val n = read(buffer, 0, minOf(buffer.size, limit - out.size()))
            if (n < 0) break
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }

    private companion object {
        const val LIVE_LINES = 12
        const val PREVIEW_BYTES = 200_000
    }
}
