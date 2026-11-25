package com.lectra.app.ui.main

import com.lectra.app.model.OutputSelection
import com.lectra.app.model.BlackboardRecording
import com.lectra.app.model.StorageDestination
import com.lectra.app.web.LectureLinks

/**
 * What the status area shows. Only states that are actually reachable in the
 * current phase exist: there is deliberately no "detected", "processing" or
 * "uploaded" state until the corresponding feature is really implemented.
 */
enum class StatusMessage {
    IDLE,
    BLACKBOARD_LINK_VALID,
    COLLABORATE_RECORDING_RECOGNISED,
}

/** Feedback shown under the link field. */
enum class LinkNotice {
    SHARED_LINK_RECEIVED,
    SHARED_TEXT_WITHOUT_LINK,

    /** A temporary access token (or other query data) was stripped from the link. */
    ACCESS_TOKEN_REMOVED,
}

data class MainUiState(
    /** Never contains a Collaborate access token: it is stripped on input. */
    val urlInput: String = "",
    val urlProblem: LectureLinks.Problem? = null,
    val linkNotice: LinkNotice? = null,
    /** Incremented on every Share-menu event so the UI can react exactly once. */
    val shareEventId: Int = 0,
    /** Independent outputs; remembered between launches. */
    val outputs: OutputSelection = OutputSelection.DEFAULT,
    val destination: StorageDestination = StorageDestination.PHONE,
    val status: StatusMessage = StatusMessage.IDLE,
    val selectedRecording: BlackboardRecording? = null,
) {
    val canDetect: Boolean get() = urlInput.isNotBlank()

    /** Always false until processing is implemented. */
    val canStartProcessing: Boolean get() = false
}
