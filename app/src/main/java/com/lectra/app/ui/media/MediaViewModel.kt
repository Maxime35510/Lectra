package com.lectra.app.ui.media

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.lectra.app.media.MediaCapabilities
import com.lectra.app.media.MediaException
import com.lectra.app.media.MediaOutput
import com.lectra.app.media.MediaPipeline
import com.lectra.app.media.MediaProbe
import com.lectra.app.media.MediaProbeResult
import com.lectra.app.media.OutputAvailability
import com.lectra.app.media.StoragePlanner
import com.lectra.app.model.OutputSelection
import com.lectra.app.model.StorageDestination
import com.lectra.app.drive.DriveAccounts
import com.lectra.app.drive.DriveAccountsStore
import com.lectra.app.drive.DriveNames
import com.lectra.app.settings.DataStorePreferencesStore
import com.lectra.app.settings.UserPreferences
import com.lectra.app.transcription.DevicePolicy
import com.lectra.app.transcription.ModelManager
import com.lectra.app.transcription.WhisperModels
import com.lectra.app.work.JobRecord
import com.lectra.app.work.JobRepository
import com.lectra.app.work.ProcessingService
import kotlinx.coroutines.Dispatchers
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
    /** The user's remembered choice (shared with the Home checkboxes). */
    val outputs: OutputSelection = OutputSelection.DEFAULT,
    val preferences: UserPreferences = UserPreferences(),
    val freeBytes: Long = 0,
    val error: String? = null,
    val modelInstalled: Boolean = false,
    val modelSizeBytes: Long = 0,
    val drive: DriveAccounts = DriveAccounts(),
) {
    val destination: StorageDestination get() = preferences.destination

    /** A Drive destination needs a connected account. */
    val destinationReady: Boolean get() = !destination.usesGoogleDrive || drive.activeAccount != null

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
    val canQueue: Boolean get() = probe != null && selected.isNotEmpty() && !probing && enoughSpace && destinationReady
}

/**
 * Prepares a job from a local file and adds it to the persistent queue. The
 * job itself runs in [ProcessingService]; this ViewModel never processes media.
 */
class MediaViewModel(application: Application) : AndroidViewModel(application) {
    private val pipeline = MediaPipeline(application)
    private val models = ModelManager(application)
    private val preferences = DataStorePreferencesStore(application)
    private val _state = MutableStateFlow(MediaUiState())
    val state: StateFlow<MediaUiState> = _state.asStateFlow()
    private var sourceUri: Uri? = null

    init {
        viewModelScope.launch {
            preferences.preferences.collect { saved -> _state.update { it.copy(outputs = saved.outputs, preferences = saved) } }
        }
        viewModelScope.launch {
            DriveAccountsStore.get(application).state.collect { drive -> _state.update { it.copy(drive = drive) } }
        }
        refreshDevice()
    }

    fun refreshDevice() {
        viewModelScope.launch {
            val model = WhisperModels.byId(DevicePolicy.DEFAULT_MODEL_ID)!!
            val (installed, free) = withContext(Dispatchers.IO) { models.isInstalled(model) to pipeline.freeBytes() }
            _state.update { it.copy(modelInstalled = installed, modelSizeBytes = model.sizeBytes, freeBytes = free) }
        }
    }

    fun onFileChosen(uri: Uri) {
        sourceUri = uri
        // Lets the background service (and a later resume or retry) read the
        // file after this screen is gone. Released when the job completes.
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

    /** Forgets the selected file (the file itself is never touched). */
    fun clear() {
        sourceUri?.let { uri ->
            runCatching { getApplication<Application>().contentResolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
        sourceUri = null
        _state.update { it.copy(probe = null, availability = emptyMap(), error = null, probing = false) }
    }

    /**
     * Adds the selected file to the queue and starts the queue. The job keeps
     * the outputs, destination and folder chosen now. [allowModelDownload]
     * follows the user's confirmation.
     */
    fun enqueue(allowModelDownload: Boolean, onQueued: () -> Unit = {}) {
        val s = _state.value
        val probe = s.probe ?: return
        val uri = sourceUri ?: return
        if (!s.canQueue || (s.needsModelDownload && !allowModelDownload)) return
        val destination = s.destination
        // The job keeps the account and folder chosen now: switching later never redirects it.
        val account = s.drive.activeAccount.takeIf { destination.usesGoogleDrive }
        val record = JobRecord(
            id = UUID.randomUUID().toString(),
            title = probe.displayName.substringBeforeLast('.').ifBlank { probe.displayName },
            sourceUri = uri.toString(),
            displayName = probe.displayName,
            outputs = s.selected,
            destination = destination,
            folderUri = s.preferences.folderUri,
            durationUs = probe.durationUs,
            allowModelDownload = allowModelDownload,
            createdAt = System.currentTimeMillis(),
            googleAccount = account?.email,
            driveRootId = account?.folderId,
            driveRootName = account?.let { it.folderName ?: "My Drive/${DriveNames.ROOT}" },
            // "Phone + Google Drive" always keeps the phone copy.
            deleteLocalAfterUpload = destination == StorageDestination.GOOGLE_DRIVE && s.preferences.deleteAfterUpload,
        )
        viewModelScope.launch {
            JobRepository.get(getApplication()).add(record)
            ProcessingService.startQueue(getApplication())
            // The permission now belongs to the job; do not release it here.
            sourceUri = null
            _state.update { it.copy(probe = null, availability = emptyMap(), error = null) }
            onQueued()
        }
    }
}
