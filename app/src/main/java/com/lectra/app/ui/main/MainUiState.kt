package com.lectra.app.ui.main

import com.lectra.app.model.OutputSelection
import com.lectra.app.model.ProcessingMode
import com.lectra.app.model.StorageDestination
import com.lectra.app.web.BlackboardUrl

/**
 * What the status area shows. Only states that are actually reachable in the
 * current phase exist: there is deliberately no "detected", "processing" or
 * "uploaded" state until the corresponding feature is really implemented.
 */
enum class StatusMessage {
    IDLE,
    URL_VALID_DETECTION_NOT_IMPLEMENTED,
}

/** Feedback after receiving a link from the Share menu. */
enum class ShareNotice {
    LINK_RECEIVED,
    NO_LINK_FOUND,
}

data class MainUiState(
    val urlInput: String = "",
    val urlProblem: BlackboardUrl.Problem? = null,
    val shareNotice: ShareNotice? = null,
    /** Incremented on every Share-menu event so the UI can react exactly once. */
    val shareEventId: Int = 0,
    val mode: ProcessingMode = ProcessingMode.QUICK_STUDY,
    /** Remembered so that switching away from Custom and back keeps the user's choice. */
    val customOutputs: OutputSelection = OutputSelection.QUICK_STUDY,
    val destination: StorageDestination = StorageDestination.PHONE,
    val status: StatusMessage = StatusMessage.IDLE,
) {
    val outputs: OutputSelection
        get() = when (mode) {
            ProcessingMode.QUICK_STUDY -> OutputSelection.QUICK_STUDY
            ProcessingMode.FULL_ARCHIVE -> OutputSelection.FULL_ARCHIVE
            ProcessingMode.CUSTOM -> customOutputs
        }

    val outputsEditable: Boolean get() = mode == ProcessingMode.CUSTOM

    val canDetect: Boolean get() = urlInput.isNotBlank()

    /** Always false in Phase 1: processing does not exist yet. */
    val canStartProcessing: Boolean get() = false
}
