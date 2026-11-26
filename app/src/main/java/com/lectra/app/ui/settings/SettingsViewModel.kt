package com.lectra.app.ui.settings

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.lectra.app.media.MediaPipeline
import com.lectra.app.settings.DataStorePreferencesStore
import com.lectra.app.settings.ThemeMode
import com.lectra.app.settings.UserPreferences
import com.lectra.app.storage.OutputFolder
import com.lectra.app.work.JobRepository
import com.lectra.app.work.JobStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class SettingsUiState(
    val preferences: UserPreferences = UserPreferences(),
    val folderState: OutputFolder.State = OutputFolder.State.DEFAULT,
    val freeBytes: Long = 0,
    val temporaryBytes: Long = 0,
    val message: String? = null,
)

class SettingsViewModel(application: Application) : AndroidViewModel(application) {
    private val store = DataStorePreferencesStore(application)
    private val pipeline = MediaPipeline(application)
    private val _state = MutableStateFlow(SettingsUiState())
    val state: StateFlow<SettingsUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            store.preferences.collect { prefs ->
                _state.update { it.copy(preferences = prefs) }
                refreshStorage()
            }
        }
    }

    /** Re-checks the folder (permission revoked, folder deleted) and the storage figures. */
    fun refreshStorage() {
        viewModelScope.launch {
            val folderUri = _state.value.preferences.folderUri
            val (folder, free, temp) = withContext(Dispatchers.IO) {
                Triple(OutputFolder.state(getApplication(), folderUri), pipeline.freeBytes(), pipeline.workBytes())
            }
            _state.update { it.copy(folderState = folder, freeBytes = free, temporaryBytes = temp) }
        }
    }

    fun setTheme(theme: ThemeMode) = save { it.copy(theme = theme) }
    fun setWifiOnly(value: Boolean) = save { it.copy(wifiOnly = value) }
    fun setChargingOnly(value: Boolean) = save { it.copy(chargingOnly = value) }
    fun setNotificationSound(value: Boolean) = save { it.copy(notificationSound = value) }
    fun setDeleteAfterUpload(value: Boolean) = save { it.copy(deleteAfterUpload = value) }

    /** Default for new lectures; existing jobs keep their destination. */
    fun setDestination(destination: com.lectra.app.model.StorageDestination) = save { it.copy(destination = destination) }

    /** A folder picked with the system folder picker. Existing jobs keep their own folder. */
    fun onFolderPicked(tree: Uri) {
        viewModelScope.launch {
            val app = getApplication<Application>()
            val previous = store.preferences.first().folderUri
            val name = withContext(Dispatchers.IO) {
                runCatching { OutputFolder.takePermission(app, tree) }.getOrElse {
                    _state.update { s -> s.copy(message = "Lectra could not keep access to this folder.") }
                    return@withContext null
                }
                OutputFolder.displayName(app, tree.toString()) ?: "Chosen folder"
            } ?: return@launch
            store.update { it.copy(folderUri = tree.toString(), folderName = name) }
            if (previous != null && previous != tree.toString()) releaseIfUnused(previous)
            _state.update { it.copy(message = "New files will be saved in \"$name\". Jobs already queued keep their folder.") }
        }
    }

    fun resetFolder() {
        viewModelScope.launch {
            val previous = store.preferences.first().folderUri ?: return@launch
            store.update { it.copy(folderUri = null, folderName = null) }
            releaseIfUnused(previous)
            _state.update { it.copy(message = "New files will be saved in ${OutputFolder.DEFAULT_LABEL}.") }
        }
    }

    /** Keeps the folder grant while a queued or interrupted job still needs it. */
    private suspend fun releaseIfUnused(folderUri: String) {
        val stillUsed = JobRepository.get(getApplication()).jobs.value.any { it.folderUri == folderUri && it.status.isActive }
        if (!stillUsed) OutputFolder.releasePermission(getApplication(), folderUri)
    }

    /** Deletes temporary work that no queued, running or interrupted job needs. */
    fun clearTemporaryFiles() {
        viewModelScope.launch {
            val keep = JobRepository.get(getApplication()).jobs.value
                .filter { it.status == JobStatus.RUNNING || it.status == JobStatus.INTERRUPTED || it.status == JobStatus.QUEUED }
                .map { it.id }.toSet()
            val freed = withContext(Dispatchers.IO) {
                val before = pipeline.workBytes()
                pipeline.deleteUnresumableWork()
                pipeline.resumableJobs().filter { it.jobId !in keep }.forEach { pipeline.discard(it.jobId) }
                before - pipeline.workBytes()
            }
            _state.update { it.copy(message = if (freed > 0) "Temporary files deleted." else "There were no temporary files to delete.") }
            refreshStorage()
        }
    }

    fun dismissMessage() = _state.update { it.copy(message = null) }

    private fun save(transform: (UserPreferences) -> UserPreferences) {
        viewModelScope.launch { store.update(transform) }
    }
}
