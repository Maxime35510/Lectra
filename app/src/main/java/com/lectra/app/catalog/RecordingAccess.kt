package com.lectra.app.catalog

import com.lectra.app.model.Availability
import com.lectra.app.model.BlackboardRecording

/**
 * What Blackboard Collaborate officially offers for a recording, and how
 * Lectra explains it. Pure Kotlin, unit-tested.
 *
 * The flags come from the recordings list that Collaborate already rendered
 * for the signed-in student (Phase 7 investigation, docs/PHASE_7.md):
 * `canDownload` is the session's "Allow recording downloads" setting, and
 * captions exist when the recording has uploaded, embedded or automatic
 * (ASR) subtitles. A flag that could not be read stays [Availability.UNKNOWN]:
 * Lectra never assumes a download is allowed.
 */
object RecordingAccess {
    /** The official Collaborate download action is wired for allowed recordings. */
    const val ACQUISITION_SUPPORTED = true

    /** Collaborate's `canDownload` flag: true, false, or null when it could not be read. */
    fun download(canDownload: Boolean?): Availability = when (canDownload) {
        true -> Availability.AVAILABLE
        false -> Availability.UNAVAILABLE
        null -> Availability.UNKNOWN
    }

    /**
     * Captions from Collaborate's subtitle flags when they were readable,
     * otherwise from the list's own "No captions" text.
     */
    fun captions(hasSubtitles: Boolean?, listSaysNoCaptions: Boolean): Availability = when {
        hasSubtitles == true -> Availability.AVAILABLE
        hasSubtitles == false -> Availability.UNAVAILABLE
        listSaysNoCaptions -> Availability.UNAVAILABLE
        else -> Availability.UNKNOWN
    }

    /** One sentence for the user: why the recording can or cannot be processed, and what to do. */
    fun explanation(recording: BlackboardRecording, acquisitionSupported: Boolean = ACQUISITION_SUPPORTED): String =
        when (recording.authorizedDownload) {
            Availability.UNAVAILABLE ->
                "Collaborate's download option (\"Allow recording downloads\") is off for this session, so Lectra " +
                    "cannot download it from Blackboard yet. This is a Collaborate setting; it does not say what your " +
                    "institution allows. You can watch it in the player, ask for the option to be turned on" +
                    (if (recording.captions == Availability.AVAILABLE) "" else " or for captions") +
                    ", or import a copy you were given."
            Availability.AVAILABLE ->
                if (acquisitionSupported) {
                    "Blackboard allows downloading this recording. Lectra will use Collaborate's download option."
                } else {
                    "Blackboard allows downloading this recording, but Lectra cannot download from Blackboard yet. " +
                        "Download it from Blackboard on a computer, then import the file."
                }
            Availability.UNKNOWN ->
                "Lectra could not confirm that Blackboard allows downloading this recording, so it will not download it. " +
                    "Refresh the module to check again."
        }
}
