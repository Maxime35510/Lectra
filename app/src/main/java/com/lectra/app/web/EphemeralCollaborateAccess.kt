package com.lectra.app.web

import java.net.URI

/**
 * Holds at most one still-valid Collaborate playback URL in process memory.
 * The value is never exposed through UI state, persistence, logs or toString().
 */
class EphemeralCollaborateAccess {
    private var playbackUrl: String? = null
    private var recordingId: String? = null

    /** Captures a playback link of the active institution's Collaborate ([hosts]); false otherwise. */
    fun capture(input: String, hosts: com.lectra.app.institution.LinkHosts?): Boolean {
        val trimmed = input.trim()
        val result = LectureLinks.validate(trimmed, hosts) as? LectureLinks.Result.Valid ?: return false
        val link = result.link as? LectureLink.CollaborateRecording ?: return false
        val uri = try {
            URI(trimmed)
        } catch (_: Exception) {
            return false
        }
        val hasTemporaryToken = uri.rawQuery
            ?.split('&')
            ?.any { parameter -> parameter.substringBefore('=').equals("authToken", ignoreCase = true) }
            ?: false
        if (!hasTemporaryToken) return false

        // Drop fragments but retain the query only in this private, in-memory holder.
        playbackUrl = URI(
            "https",
            null,
            link.host,
            -1,
            uri.rawPath,
            uri.rawQuery,
            null,
        ).toASCIIString()
        recordingId = link.recordingId
        return true
    }

    fun consume(recording: LectureLink.CollaborateRecording): String? {
        if (recording.recordingId != recordingId) return null
        return playbackUrl.also { clear() }
    }

    fun clear() {
        playbackUrl = null
        recordingId = null
    }

    override fun toString(): String = "EphemeralCollaborateAccess(redacted)"
}
