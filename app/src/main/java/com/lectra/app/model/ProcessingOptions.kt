package com.lectra.app.model

/** The files the user wants to obtain for a lecture. */
data class OutputSelection(
    val video: Boolean,
    val audio: Boolean,
    val transcript: Boolean,
) {
    val isEmpty: Boolean get() = !video && !audio && !transcript

    companion object {
        /** First launch: a transcript only. Later launches restore the user's last choice. */
        val DEFAULT = OutputSelection(video = false, audio = false, transcript = true)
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
