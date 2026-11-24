package com.lectra.app.model

/** How a lecture is processed. Each mode except [CUSTOM] fixes the outputs. */
enum class ProcessingMode {
    QUICK_STUDY,
    FULL_ARCHIVE,
    CUSTOM,
}

/** The files the user wants to obtain for a lecture. */
data class OutputSelection(
    val video: Boolean,
    val audio: Boolean,
    val transcript: Boolean,
) {
    val isEmpty: Boolean get() = !video && !audio && !transcript

    companion object {
        val QUICK_STUDY = OutputSelection(video = false, audio = false, transcript = true)
        val FULL_ARCHIVE = OutputSelection(video = true, audio = true, transcript = true)
    }
}

enum class OutputType { VIDEO, AUDIO, TRANSCRIPT }

fun OutputSelection.toggle(type: OutputType): OutputSelection = when (type) {
    OutputType.VIDEO -> copy(video = !video)
    OutputType.AUDIO -> copy(audio = !audio)
    OutputType.TRANSCRIPT -> copy(transcript = !transcript)
}

/** Where finished files are stored. */
enum class StorageDestination {
    PHONE,
    GOOGLE_DRIVE,
    PHONE_AND_DRIVE,
    ;

    val usesGoogleDrive: Boolean get() = this != PHONE
}
