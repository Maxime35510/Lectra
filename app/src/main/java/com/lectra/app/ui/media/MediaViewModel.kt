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
import com.lectra.app.work.DuplicateCheck
import com.lectra.app.work.SourceKind
import com.lectra.app.model.BlackboardRecording
import com.lectra.app.catalog.AccountKey
import com.lectra.app.util.FileNames
import com.lectra.app.storage.SharedImports
import com.lectra.app.transcription.SubtitleConverter
import com.lectra.app.transcription.SubtitleException
import com.lectra.app.work.ProcessingService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import com.lectra.app.acquisition.AcquisitionRules
import com.lectra.app.acquisition.OfferKind
import com.lectra.app.work.AcquisitionState
import java.io.InputStreamReader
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
    /** A media file, or a captions file converted without Whisper. */
    val kind: SourceKind = SourceKind.MEDIA,
    /** Number of caption lines, for a captions file. */
    val captionLines: Int = 0,
    /** A shared file is being copied into Lectra's private storage. */
    val importing: Boolean = false,
    val importProgress: Float = 0f,
    val duplicate: DuplicateCheck.Result = DuplicateCheck.Result.None,
    /** The user confirmed processing again a file already processed. */
    val duplicateConfirmed: Boolean = false,
) {
    val destination: StorageDestination get() = preferences.destination

    /** A Drive destination needs a connected account. */
    val destinationReady: Boolean get() = !destination.usesGoogleDrive || drive.activeAccount != null

    /** Outputs that will actually be produced for this file. */
    val selected: Set<MediaOutput>
        get() = if (kind == SourceKind.SUBTITLES) setOf(MediaOutput.TRANSCRIPT_TXT) else listOfNotNull(
            MediaOutput.VIDEO_MP4.takeIf { outputs.video },
            MediaOutput.AUDIO_M4A.takeIf { outputs.audio },
            MediaOutput.TRANSCRIPT_TXT.takeIf { outputs.transcript },
        ).filter { availability[it] == OutputAvailability.Available }.toSet()

    val requiredBytes: Long
        get() = probe?.let {
            if (kind == SourceKind.SUBTITLES) 2 * (it.sizeBytes ?: SubtitleConverter.MAX_FILE_BYTES) else StoragePlanner.peakEstimate(it, selected)
        } ?: 0
    val enoughSpace: Boolean get() = StoragePlanner.hasEnoughSpace(requiredBytes, freeBytes)
    val needsModelDownload: Boolean get() = kind == SourceKind.MEDIA && MediaOutput.TRANSCRIPT_TXT in selected && !modelInstalled
    val inProgressDuplicate: Boolean get() = duplicate is DuplicateCheck.Result.InProgress
    val needsDuplicateConfirmation: Boolean get() = duplicate is DuplicateCheck.Result.AlreadyDone && !duplicateConfirmed
    val canQueue: Boolean
        get() = probe != null && selected.isNotEmpty() && !probing && !importing && enoughSpace && destinationReady && !inProgressDuplicate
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
    private var privateSource = false
    private var fingerprint: String? = null

    /** Private copies of shared files that no job uses are deleted once per start, before any new import. */
    private val cleanup = viewModelScope.launch(Dispatchers.IO) {
        runCatching {
            val jobs = JobRepository.get(application).jobs.value
            SharedImports.deleteUnreferenced(application, jobs.map { it.sourceUri })
        }
    }

    init {
        viewModelScope.launch {
            preferences.preferences.collect { saved ->
                _state.update { it.copy(outputs = saved.outputs, preferences = saved) }
                // A duplicate depends on the outputs asked for.
                if (fingerprint != null) checkDuplicate()
            }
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

    /** A file picked in Android's document picker (read permission kept for the job). */
    fun onFileChosen(uri: Uri) {
        discardPrivateCopy()
        // Lets the background service (and a later resume or retry) read the
        // file after this screen is gone. Released when the job completes.
        runCatching {
            getApplication<Application>().contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        select(uri, isPrivate = false)
    }

    /**
     * A file received from Android's Share menu. Its read permission ends
     * with this screen, so it is copied into Lectra's private storage first.
     */
    fun onSharedFile(uri: Uri) {
        discardPrivateCopy()
        sourceUri = null
        _state.update {
            it.copy(
                importing = true, importProgress = 0f, probing = false, probe = null, error = null, availability = emptyMap(),
                duplicate = DuplicateCheck.Result.None, duplicateConfirmed = false,
            )
        }
        viewModelScope.launch {
            cleanup.join()
            try {
                val copy = withContext(Dispatchers.IO) {
                    SharedImports.copy(getApplication(), uri) { f -> _state.update { it.copy(importProgress = f) } }
                }
                _state.update { it.copy(importing = false) }
                select(copy, isPrivate = true)
            } catch (e: MediaException) {
                _state.update { it.copy(importing = false, error = e.message) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(importing = false, error = "The shared file could not be imported (${e.javaClass.simpleName}).") }
            }
        }
    }

    /** A shared file Lectra cannot use: nothing is read or copied. */
    fun onUnsupportedShare() {
        discardPrivateCopy()
        sourceUri = null
        _state.update {
            it.copy(
                importing = false, probing = false, probe = null, availability = emptyMap(),
                duplicate = DuplicateCheck.Result.None, duplicateConfirmed = false,
                error = "Lectra can import audio, video and captions files (.vtt, .srt).",
            )
        }
    }

    private fun select(uri: Uri, isPrivate: Boolean) {
        sourceUri = uri
        privateSource = isPrivate
        fingerprint = null
        _state.update {
            it.copy(probing = true, probe = null, error = null, duplicate = DuplicateCheck.Result.None, duplicateConfirmed = false, captionLines = 0)
        }
        viewModelScope.launch {
            try {
                val app = getApplication<Application>()
                val (name, size) = withContext(Dispatchers.IO) { SharedImports.nameAndSize(app.contentResolver, uri) }
                val mime = runCatching { app.contentResolver.getType(uri) }.getOrNull()
                if (SubtitleConverter.isSubtitleName(name) || SubtitleConverter.isSubtitleMime(mime)) {
                    if (size != null && size > SubtitleConverter.MAX_FILE_BYTES) throw MediaException("This captions file is too large.")
                    val parsed = withContext(Dispatchers.IO) {
                        val input = app.contentResolver.openInputStream(uri) ?: throw MediaException("The file could not be opened.")
                        input.use { stream ->
                            try {
                                SubtitleConverter.parse(InputStreamReader(stream, Charsets.UTF_8))
                            } catch (e: SubtitleException) {
                                throw MediaException(e.message ?: "The captions file could not be read.")
                            }
                        }
                    }
                    val durationUs = (parsed.segments.maxOfOrNull { it.endMs } ?: 0L) * 1000
                    val noMedia = OutputAvailability.Unavailable("A captions file has no audio or video.")
                    val availability = mapOf(
                        MediaOutput.VIDEO_MP4 to noMedia,
                        MediaOutput.AUDIO_M4A to noMedia,
                        MediaOutput.WHISPER_WAV to noMedia,
                        MediaOutput.TRANSCRIPT_TXT to OutputAvailability.Available,
                    )
                    _state.update {
                        it.copy(
                            probing = false, probe = MediaProbeResult(name, size, durationUs, emptyList()), availability = availability,
                            kind = SourceKind.SUBTITLES, captionLines = parsed.segments.size,
                        )
                    }
                } else {
                    val probe = withContext(Dispatchers.IO) { MediaProbe.probe(app, uri) }
                    val availability = MediaOutput.entries.associateWith { MediaCapabilities.availability(probe, it) }
                    _state.update { it.copy(probing = false, probe = probe, availability = availability, kind = SourceKind.MEDIA) }
                }
                fingerprint = withContext(Dispatchers.IO) { SharedImports.fingerprint(app, uri, size) }
                checkDuplicate()
                refreshDevice()
            } catch (e: MediaException) {
                _state.update { it.copy(probing = false, error = e.message) }
            } catch (e: SecurityException) {
                _state.update { it.copy(probing = false, error = "Lectra is not allowed to read this file.") }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(probing = false, error = "The file could not be read (${e.javaClass.simpleName}).") }
            }
        }
    }

    /** Compares the selected file with the queue and the history (same content and outputs). */
    fun checkDuplicate() {
        viewModelScope.launch {
            val jobs = JobRepository.get(getApplication()).jobs.value
            val result = DuplicateCheck.find(jobs, fingerprint, _state.value.selected)
            _state.update { it.copy(duplicate = result) }
        }
    }

    /** The user chose to process again a file that was already processed. */
    fun confirmDuplicate() = _state.update { it.copy(duplicateConfirmed = true) }

    private fun discardPrivateCopy() {
        val uri = sourceUri
        if (privateSource && uri != null) {
            val app = getApplication<Application>()
            viewModelScope.launch(Dispatchers.IO) { SharedImports.delete(app, uri.toString()) }
        }
        privateSource = false
    }

    /** Forgets the selected file (the file itself is never touched). */
    fun clear() {
        discardPrivateCopy()
        sourceUri?.let { uri ->
            runCatching { getApplication<Application>().contentResolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
        sourceUri = null
        fingerprint = null
        _state.update {
            it.copy(
                probe = null, availability = emptyMap(), error = null, probing = false, importing = false,
                duplicate = DuplicateCheck.Result.None, duplicateConfirmed = false, kind = SourceKind.MEDIA, captionLines = 0,
            )
        }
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
        if (!s.canQueue || (s.needsModelDownload && !allowModelDownload) || s.needsDuplicateConfirmation) return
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
            sourceKind = s.kind,
            fingerprint = fingerprint,
            privateSource = privateSource,
        )
        viewModelScope.launch {
            JobRepository.get(getApplication()).add(record)
            ProcessingService.startQueue(getApplication())
            // The permission (or the private copy) now belongs to the job; do not release it here.
            sourceUri = null
            privateSource = false
            fingerprint = null
            _state.update {
                it.copy(probe = null, availability = emptyMap(), error = null, duplicate = DuplicateCheck.Result.None, duplicateConfirmed = false)
            }
            onQueued()
        }
    }

    /**
     * Phase 7.2: adds one job per allowed recording to the queue at once. Each
     * job downloads its recording through Collaborate's own download offer in
     * the background service, then is processed like any other job. Recordings
     * whose download the provider does not allow are never queued; recordings
     * already in Downloads are skipped. [allowAgain] lists recordings the
     * student confirmed to process again. Returns through [onDone] the number of
     * jobs queued and the problems met.
     */
    fun enqueueRecordings(
        recordings: List<BlackboardRecording>,
        /** The active institution the recordings were listed for (Courses shows only its catalog). */
        institution: com.lectra.app.institution.Institution?,
        accountKey: String?,
        outputs: OutputSelection,
        destination: StorageDestination,
        allowAgain: Set<String>,
        /** Confirmations the student just gave in New lecture (Phase 7.6), saved before the eligibility check. */
        confirmModules: Set<String> = emptySet(),
        acceptConditions: Boolean = false,
        onDone: (queued: Int, problem: String?) -> Unit,
    ) {
        viewModelScope.launch {
            val app = getApplication<Application>()
            try {
                if (institution == null) throw MediaException("Choose your institution in Settings first.")
                if (!AccountKey.isKnown(accountKey)) throw MediaException("Reconnect Blackboard to confirm your account.")
                val wanted = listOfNotNull(
                    MediaOutput.VIDEO_MP4.takeIf { outputs.video },
                    MediaOutput.AUDIO_M4A.takeIf { outputs.audio },
                    MediaOutput.TRANSCRIPT_TXT.takeIf { outputs.transcript },
                ).toSet()
                if (wanted.isEmpty()) throw MediaException("Choose at least one output.")
                val s = _state.value
                val driveAccount = s.drive.activeAccount.takeIf { destination.usesGoogleDrive }
                if (destination.usesGoogleDrive && driveAccount == null) throw MediaException("Connect Google Drive first.")
                val repo = JobRepository.get(app)
                // Collaborate's own download, or the institution's written authorization with the student's
                // confirmations (Phase 7.6); read again here, after New lecture saved them.
                val access = withContext(kotlinx.coroutines.Dispatchers.IO) {
                    val store = com.lectra.app.acquisition.PersonalUseStore
                    val policy = com.lectra.app.acquisition.InstitutionPolicies.forInstitution(institution)
                    if (policy != null) {
                        if (acceptConditions) store.acceptConditions(app, policy)
                        confirmModules.forEach { store.confirmModule(app, policy, accountKey!!, it) }
                    }
                    store.access(app, policy, accountKey)
                }
                var queued = 0
                var skipped = 0
                for (recording in recordings.distinctBy { it.id }) {
                    val route = com.lectra.app.acquisition.AcquisitionEligibility.of(recording, access).route
                    if (route == null) { skipped++; continue }
                    val key = DuplicateCheck.recording(institution.id, accountKey!!, recording.id)
                    when (DuplicateCheck.find(repo.jobs.value, key, wanted)) {
                        is DuplicateCheck.Result.InProgress -> { skipped++; continue }
                        is DuplicateCheck.Result.AlreadyDone -> if (recording.id !in allowAgain) { skipped++; continue }
                        DuplicateCheck.Result.None -> Unit
                    }
                    val id = UUID.randomUUID().toString()
                    // The institution route reads the player's media only; no caption file exists through it.
                    val kind = if (route == com.lectra.app.acquisition.DownloadRoute.INSTITUTION_AUTHORIZED_PLAYBACK) OfferKind.RECORDING
                    else AcquisitionRules.kind(wanted, recording.captions)
                    val captions = kind == OfferKind.CAPTIONS
                    val file = java.io.File(java.io.File(SharedImports.dir(app), id), if (captions) AcquisitionRules.CAPTIONS_FILE else AcquisitionRules.RECORDING_FILE)
                    val base = FileNames.sanitizeBase(recording.title).take(100)
                    repo.add(
                        JobRecord(
                            id = id,
                            title = recording.title,
                            sourceUri = android.net.Uri.fromFile(file).toString(),
                            displayName = base + if (captions) ".vtt" else ".mp4",
                            outputs = wanted,
                            destination = destination,
                            folderUri = s.preferences.folderUri,
                            durationUs = (AcquisitionRules.parseDurationMs(recording.duration) ?: 0L) * 1000,
                            institutionId = institution.id,
                            accountKey = accountKey,
                            recordingId = recording.id,
                            allowModelDownload = true,
                            createdAt = System.currentTimeMillis(),
                            googleAccount = driveAccount?.email,
                            driveRootId = driveAccount?.folderId,
                            driveRootName = driveAccount?.let { it.folderName ?: "My Drive/${DriveNames.ROOT}" },
                            deleteLocalAfterUpload = destination == StorageDestination.GOOGLE_DRIVE && s.preferences.deleteAfterUpload,
                            courseId = recording.courseId,
                            courseName = recording.courseName,
                            fingerprint = key,
                            recordedAt = recording.date,
                            privateSource = true,
                            sourceKind = if (captions) SourceKind.SUBTITLES else SourceKind.MEDIA,
                            acquisition = AcquisitionState.PENDING,
                            acquisitionRoute = route,
                        ),
                    )
                    queued++
                }
                if (queued > 0) runCatching { ProcessingService.startQueue(app) }
                onDone(
                    queued,
                    when {
                        queued == 0 -> "These recordings are already in Downloads or cannot be downloaded."
                        skipped > 0 -> "$skipped recording${if (skipped == 1) " was" else "s were"} skipped (already in Downloads, or download option off)."
                        else -> null
                    },
                )
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                onDone(0, if (e is MediaException) e.message else "The recordings could not be queued (${e.javaClass.simpleName}).")
            }
        }
    }
}
