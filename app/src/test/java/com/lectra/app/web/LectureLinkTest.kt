package com.lectra.app.web

import com.lectra.app.web.LectureLinks.Problem
import com.lectra.app.web.LectureLinks.Result
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LectureLinkTest {

    // Synthetic values only. Never put a real token in tests.
    private val recordingId = "0123456789abcdef0123456789abcdef"
    private val fakeToken = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJ0ZXN0In0.c2lnbmF0dXJl"
    private val collabBase = "https://au.bbcollab.com/collab/ui/session/playback/load/$recordingId"

    private fun problemOf(input: String): Problem? =
        (LectureLinks.validate(input, psb) as? Result.Invalid)?.problem

    private fun validOf(input: String): Result.Valid = LectureLinks.validate(input, psb) as Result.Valid

    private val psb = com.lectra.app.institution.TestInstitutions.PSB.linkHosts

    // ---- Blackboard Learn ----

    @Test
    fun `accepts a normal Blackboard Ultra course link`() {
        val url = "https://psbacademyedu.blackboard.com/ultra/courses/_12345_1/outline"
        assertEquals(Result.Valid(LectureLink.BlackboardLearn(url)), LectureLinks.validate(url, psb))
    }

    @Test
    fun `accepts host in any letter case and trims surrounding spaces`() {
        val url = "https://PSBAcademyEdu.Blackboard.com/ultra/stream"
        assertEquals(LectureLink.BlackboardLearn(url), validOf("  $url \n").link)
    }

    @Test
    fun `accepts explicit default https port`() {
        assertNull(problemOf("https://psbacademyedu.blackboard.com:443/ultra"))
    }

    @Test
    fun `strips credential-like query parameters from Blackboard links`() {
        val result = validOf("https://psbacademyedu.blackboard.com/ultra/x?course=1&session_token=abc#frag")
        assertEquals("https://psbacademyedu.blackboard.com/ultra/x", result.link.displayUrl)
        assertTrue(result.removedSensitiveData)
    }

    @Test
    fun `keeps harmless query parameters on Blackboard links`() {
        val url = "https://psbacademyedu.blackboard.com/ultra/x?course_id=_1_1"
        val result = validOf(url)
        assertEquals(url, result.link.displayUrl)
        assertFalse(result.removedSensitiveData)
    }

    // ---- Blackboard Collaborate ----

    @Test
    fun `accepts a Collaborate playback link and drops the access token`() {
        val result = validOf("$collabBase?authToken=$fakeToken")
        val link = result.link as LectureLink.CollaborateRecording
        assertEquals("au.bbcollab.com", link.host)
        assertEquals(recordingId, link.recordingId)
        assertEquals(collabBase, link.displayUrl)
        assertTrue(result.removedSensitiveData)
    }

    @Test
    fun `token never appears in the parsed link`() {
        val result = validOf("$collabBase?authToken=$fakeToken")
        assertFalse(result.toString().contains(fakeToken))
        assertFalse(result.link.displayUrl.contains("authToken"))
    }

    @Test
    fun `accepts a Collaborate playback link without token`() {
        val result = validOf(collabBase)
        assertEquals(collabBase, result.link.displayUrl)
        assertFalse(result.removedSensitiveData)
    }

    @Test
    fun `normalises recording id to lower case and accepts trailing slash`() {
        val upper = "https://AU.BBCOLLAB.COM/collab/ui/session/playback/load/${recordingId.uppercase()}/"
        assertEquals(collabBase, validOf(upper).link.displayUrl)
    }

    @Test
    fun `rejects other Collaborate paths`() {
        assertEquals(Problem.UNSUPPORTED_COLLABORATE_LINK, problemOf("https://au.bbcollab.com/collab/ui/session/join/abc"))
        assertEquals(Problem.UNSUPPORTED_COLLABORATE_LINK, problemOf("https://au.bbcollab.com/"))
        assertEquals(
            Problem.UNSUPPORTED_COLLABORATE_LINK,
            problemOf("https://au.bbcollab.com/collab/ui/session/playback/load/not-a-recording-id"),
        )
        assertEquals(
            Problem.UNSUPPORTED_COLLABORATE_LINK,
            problemOf("https://au.bbcollab.com/collab/ui/session/playback/load/$recordingId/extra"),
        )
    }

    @Test
    fun `rejects other Collaborate regions and look-alikes`() {
        assertEquals(Problem.WRONG_HOST, problemOf("https://us.bbcollab.com/collab/ui/session/playback/load/$recordingId"))
        assertEquals(Problem.WRONG_HOST, problemOf("https://au.bbcollab.com.evil.example/collab/ui/session/playback/load/$recordingId"))
        assertEquals(Problem.WRONG_HOST, problemOf("https://bbcollab.com/collab/ui/session/playback/load/$recordingId"))
    }

    @Test
    fun `rejects plain http Collaborate links`() {
        assertEquals(Problem.NOT_HTTPS, problemOf("http://au.bbcollab.com/collab/ui/session/playback/load/$recordingId"))
    }

    // ---- Generic rules ----

    @Test
    fun `rejects empty and blank input`() {
        assertEquals(Problem.EMPTY, problemOf(""))
        assertEquals(Problem.EMPTY, problemOf("   "))
    }

    @Test
    fun `rejects other schemes`() {
        assertEquals(Problem.NOT_HTTPS, problemOf("http://psbacademyedu.blackboard.com/ultra"))
        assertEquals(Problem.NOT_HTTPS, problemOf("javascript:alert(1)"))
        assertEquals(Problem.NOT_HTTPS, problemOf("file:///sdcard/x.html"))
        assertEquals(Problem.NOT_HTTPS, problemOf("intent://psbacademyedu.blackboard.com/#Intent;end"))
    }

    @Test
    fun `rejects text without scheme`() {
        assertEquals(Problem.MALFORMED, problemOf("psbacademyedu.blackboard.com/ultra"))
    }

    @Test
    fun `rejects other hosts including look-alikes and subdomains`() {
        assertEquals(Problem.WRONG_HOST, problemOf("https://example.com/ultra"))
        assertEquals(Problem.WRONG_HOST, problemOf("https://blackboard.com/ultra"))
        assertEquals(Problem.WRONG_HOST, problemOf("https://psbacademyedu.blackboard.com.evil.example/ultra"))
        assertEquals(Problem.WRONG_HOST, problemOf("https://evil.psbacademyedu.blackboard.com/ultra"))
    }

    @Test
    fun `rejects embedded credentials`() {
        assertEquals(Problem.HAS_CREDENTIALS, problemOf("https://user:pass@psbacademyedu.blackboard.com/ultra"))
    }

    @Test
    fun `rejects custom ports`() {
        assertEquals(Problem.CUSTOM_PORT, problemOf("https://psbacademyedu.blackboard.com:8443/ultra"))
    }

    @Test
    fun `rejects whitespace and control characters inside the link`() {
        assertEquals(Problem.MALFORMED, problemOf("https://psbacademyedu.blackboard.com/ul tra"))
        assertEquals(Problem.MALFORMED, problemOf("https://psbacademyedu.blackboard.com/\u0000"))
    }

    @Test
    fun `rejects overly long links`() {
        val long = "https://psbacademyedu.blackboard.com/" + "a".repeat(LectureLinks.MAX_URL_LENGTH)
        assertEquals(Problem.TOO_LONG, problemOf(long))
    }

    @Test
    fun `stripSensitiveQuery redacts any text with token-like parameters`() {
        assertEquals("https://x.example/a", LectureLinks.stripSensitiveQuery("https://x.example/a?authToken=$fakeToken"))
        assertEquals("not a url", LectureLinks.stripSensitiveQuery("not a url?access_key=1#x"))
        assertNull(LectureLinks.stripSensitiveQuery("https://x.example/a?page=2"))
        assertNull(LectureLinks.stripSensitiveQuery("https://x.example/a"))
    }

    // ---- Share-menu extraction ----

    @Test
    fun `extracts link from typical browser share text`() {
        val shared = "Week 3 Lecture https://psbacademyedu.blackboard.com/ultra/courses/_1_1/outline"
        assertEquals(
            "https://psbacademyedu.blackboard.com/ultra/courses/_1_1/outline",
            LectureLinks.extractLink(shared),
        )
    }

    @Test
    fun `extracts first link and strips trailing punctuation`() {
        val shared = "See (https://psbacademyedu.blackboard.com/ultra). Also https://other.example"
        assertEquals("https://psbacademyedu.blackboard.com/ultra", LectureLinks.extractLink(shared))
    }

    @Test
    fun `returns null when shared text has no link`() {
        assertNull(LectureLinks.extractLink(null))
        assertNull(LectureLinks.extractLink("   "))
        assertNull(LectureLinks.extractLink("just some words"))
    }

    @Test
    fun `ignores links beyond the shared text scan limit`() {
        val shared = "x".repeat(LectureLinks.MAX_SHARED_TEXT_LENGTH) + " https://psbacademyedu.blackboard.com/"
        assertNull(LectureLinks.extractLink(shared))
    }
}
