package com.lectra.app.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EphemeralCollaborateAccessTest {
    private val recordingId = "0123456789abcdef0123456789abcdef"
    private val redacted =
        "https://au.bbcollab.com/collab/ui/session/playback/load/$recordingId"
    private val syntheticToken = "synthetic.header.signature"
    private val psb = com.lectra.app.institution.TestInstitutions.PSB.linkHosts

    @Test
    fun `temporary token is held once outside display state`() {
        val holder = EphemeralCollaborateAccess()
        assertTrue(holder.capture("$redacted?authToken=$syntheticToken", psb))
        assertFalse(holder.toString().contains(syntheticToken))

        val link = LectureLink.CollaborateRecording("au.bbcollab.com", recordingId)
        assertEquals("$redacted?authToken=$syntheticToken", holder.consume(link))
        assertNull(holder.consume(link))
    }

    @Test
    fun `does not retain token-like data from unapproved links`() {
        val holder = EphemeralCollaborateAccess()
        assertFalse(holder.capture("https://evil.example/?authToken=$syntheticToken", psb))
        assertNull(
            holder.consume(
                LectureLink.CollaborateRecording("au.bbcollab.com", recordingId),
            ),
        )
    }
}
