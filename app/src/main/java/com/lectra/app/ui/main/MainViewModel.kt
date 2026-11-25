package com.lectra.app.ui.main

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lectra.app.settings.PreferencesStore
import com.lectra.app.settings.UserPreferences
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import com.lectra.app.model.OutputType
import com.lectra.app.model.BlackboardRecording
import com.lectra.app.model.StorageDestination
import com.lectra.app.model.toggle
import com.lectra.app.web.LectureLink
import com.lectra.app.web.LectureLinks
import com.lectra.app.web.EphemeralCollaborateAccess
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * State holder for the main screen. It only validates input and keeps UI
 * selections; it performs no I/O and never reports a result it did not obtain.
 */
class MainViewModel(private val preferencesStore: PreferencesStore? = null) : ViewModel() {

    private val _state = MutableStateFlow(MainUiState())
    val state: StateFlow<MainUiState> = _state.asStateFlow()
    private val ephemeralCollaborateAccess = EphemeralCollaborateAccess()

    fun onUrlChange(value: String) {
        val bounded = value.take(LectureLinks.MAX_URL_LENGTH + 1)
        if (!ephemeralCollaborateAccess.capture(bounded)) {
            ephemeralCollaborateAccess.clear()
        }
        // A pasted Collaborate link loses its authToken immediately, so the
        // token never stays in the text field, the UI state or a screenshot.
        val stripped = strippedCollaborateLink(bounded) ?: LectureLinks.stripSensitiveQuery(bounded)
        _state.update {
            it.copy(
                urlInput = stripped ?: bounded,
                urlProblem = null,
                linkNotice = if (stripped != null) LinkNotice.ACCESS_TOKEN_REMOVED else null,
                status = StatusMessage.IDLE,
            )
        }
    }

    /** Validates the field and returns a one-shot URL for the secured WebView. */
    fun onDetectLecture(): String? {
        return when (val result = LectureLinks.validate(_state.value.urlInput)) {
            is LectureLinks.Result.Invalid -> _state.update {
                it.copy(urlProblem = result.problem, status = StatusMessage.IDLE)
            }.let { null }
            is LectureLinks.Result.Valid -> {
                _state.update {
                    it.copy(
                        urlInput = result.link.displayUrl,
                        urlProblem = null,
                        linkNotice = if (result.removedSensitiveData) LinkNotice.ACCESS_TOKEN_REMOVED else it.linkNotice,
                        status = when (result.link) {
                            is LectureLink.BlackboardLearn -> StatusMessage.BLACKBOARD_LINK_VALID
                            is LectureLink.CollaborateRecording -> StatusMessage.COLLABORATE_RECORDING_RECOGNISED
                        },
                    )
                }
                when (val link = result.link) {
                    is LectureLink.BlackboardLearn -> link.displayUrl
                    is LectureLink.CollaborateRecording ->
                        ephemeralCollaborateAccess.consume(link) ?: link.displayUrl
                }
            }
        }
    }

    /** Handles text received from Android's Share menu. Never starts any work. */
    fun onSharedText(text: String?) {
        val link = LectureLinks.extractLink(text)
        _state.update {
            if (link == null) {
                it.copy(
                    linkNotice = LinkNotice.SHARED_TEXT_WITHOUT_LINK,
                    shareEventId = it.shareEventId + 1,
                )
            } else {
                if (!ephemeralCollaborateAccess.capture(link)) {
                    ephemeralCollaborateAccess.clear()
                }
                val result = LectureLinks.validate(link)
                val valid = result as? LectureLinks.Result.Valid
                // Even a rejected link must not keep a token in the UI.
                val redactedInvalid = if (valid == null) LectureLinks.stripSensitiveQuery(link) else null
                it.copy(
                    shareEventId = it.shareEventId + 1,
                    urlInput = valid?.link?.displayUrl
                        ?: (redactedInvalid ?: link).take(LectureLinks.MAX_URL_LENGTH + 1),
                    urlProblem = (result as? LectureLinks.Result.Invalid)?.problem,
                    linkNotice = if (valid?.removedSensitiveData == true || redactedInvalid != null) {
                        LinkNotice.ACCESS_TOKEN_REMOVED
                    } else {
                        LinkNotice.SHARED_LINK_RECEIVED
                    },
                    status = StatusMessage.IDLE,
                )
            }
        }
    }

    init {
        preferencesStore?.let { store ->
            viewModelScope.launch {
                val saved = store.preferences.first()
                _state.update { it.copy(outputs = saved.outputs, destination = saved.destination) }
            }
        }
    }

    fun onOutputToggled(type: OutputType) {
        _state.update { it.copy(outputs = it.outputs.toggle(type)) }
        persist()
    }

    fun onDestinationSelected(destination: StorageDestination) {
        _state.update { it.copy(destination = destination) }
        persist()
    }

    private fun persist() {
        val store = preferencesStore ?: return
        val s = _state.value
        viewModelScope.launch { store.save(UserPreferences(s.outputs, s.destination)) }
    }

    fun onRecordingSelected(recording: BlackboardRecording) {
        _state.update { it.copy(selectedRecording = recording) }
    }

    private fun strippedCollaborateLink(input: String): String? {
        val result = LectureLinks.validate(input) as? LectureLinks.Result.Valid ?: return null
        return if (result.link is LectureLink.CollaborateRecording && result.removedSensitiveData) {
            result.link.displayUrl
        } else {
            null
        }
    }

    override fun onCleared() {
        ephemeralCollaborateAccess.clear()
    }
}
