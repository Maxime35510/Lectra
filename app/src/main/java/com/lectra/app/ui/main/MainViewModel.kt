package com.lectra.app.ui.main

import androidx.lifecycle.ViewModel
import com.lectra.app.model.OutputType
import com.lectra.app.model.ProcessingMode
import com.lectra.app.model.StorageDestination
import com.lectra.app.model.toggle
import com.lectra.app.web.BlackboardUrl
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * State holder for the main screen. Phase 1 only validates input and keeps UI
 * selections; it performs no I/O and never reports a result it did not obtain.
 */
class MainViewModel : ViewModel() {

    private val _state = MutableStateFlow(MainUiState())
    val state: StateFlow<MainUiState> = _state.asStateFlow()

    fun onUrlChange(value: String) {
        _state.update {
            it.copy(
                urlInput = value.take(BlackboardUrl.MAX_URL_LENGTH + 1),
                urlProblem = null,
                shareNotice = null,
                status = StatusMessage.IDLE,
            )
        }
    }

    fun onDetectLecture() {
        when (val result = BlackboardUrl.validate(_state.value.urlInput)) {
            is BlackboardUrl.Result.Invalid -> _state.update {
                it.copy(urlProblem = result.problem, status = StatusMessage.IDLE)
            }
            // Detection itself arrives in Phase 3. Report exactly that.
            is BlackboardUrl.Result.Valid -> _state.update {
                it.copy(
                    urlInput = result.url,
                    urlProblem = null,
                    status = StatusMessage.URL_VALID_DETECTION_NOT_IMPLEMENTED,
                )
            }
        }
    }

    /** Handles text received from Android's Share menu. Never starts any work. */
    fun onSharedText(text: String?) {
        val link = BlackboardUrl.extractLink(text)
        _state.update {
            if (link == null) {
                it.copy(shareNotice = ShareNotice.NO_LINK_FOUND, shareEventId = it.shareEventId + 1)
            } else {
                it.copy(
                    shareEventId = it.shareEventId + 1,
                    urlInput = link,
                    urlProblem = (BlackboardUrl.validate(link) as? BlackboardUrl.Result.Invalid)?.problem,
                    shareNotice = ShareNotice.LINK_RECEIVED,
                    status = StatusMessage.IDLE,
                )
            }
        }
    }

    fun onModeSelected(mode: ProcessingMode) {
        _state.update { it.copy(mode = mode) }
    }

    fun onOutputToggled(type: OutputType) {
        _state.update {
            if (!it.outputsEditable) it else it.copy(customOutputs = it.customOutputs.toggle(type))
        }
    }

    fun onDestinationSelected(destination: StorageDestination) {
        _state.update { it.copy(destination = destination) }
    }
}
