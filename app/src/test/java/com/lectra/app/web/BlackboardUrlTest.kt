package com.lectra.app.web

import com.lectra.app.web.BlackboardUrl.Problem
import com.lectra.app.web.BlackboardUrl.Result
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BlackboardUrlTest {

    private fun problemOf(input: String): Problem? =
        (BlackboardUrl.validate(input) as? Result.Invalid)?.problem

    @Test
    fun `accepts a normal Blackboard Ultra course link`() {
        val url = "https://psbacademyedu.blackboard.com/ultra/courses/_12345_1/outline"
        assertEquals(Result.Valid(url), BlackboardUrl.validate(url))
    }

    @Test
    fun `accepts host in any letter case and trims surrounding spaces`() {
        val url = "https://PSBAcademyEdu.Blackboard.com/ultra/stream"
        assertEquals(Result.Valid(url), BlackboardUrl.validate("  $url \n"))
    }

    @Test
    fun `accepts explicit default https port`() {
        assertNull(problemOf("https://psbacademyedu.blackboard.com:443/ultra"))
    }

    @Test
    fun `rejects empty and blank input`() {
        assertEquals(Problem.EMPTY, problemOf(""))
        assertEquals(Problem.EMPTY, problemOf("   "))
    }

    @Test
    fun `rejects plain http`() {
        assertEquals(Problem.NOT_HTTPS, problemOf("http://psbacademyedu.blackboard.com/ultra"))
    }

    @Test
    fun `rejects other schemes`() {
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
        assertEquals(Problem.WRONG_HOST, problemOf("https://psbacademyedu-blackboard.com/ultra"))
    }

    @Test
    fun `rejects embedded credentials`() {
        assertEquals(
            Problem.HAS_CREDENTIALS,
            problemOf("https://user:pass@psbacademyedu.blackboard.com/ultra"),
        )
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
        val long = "https://psbacademyedu.blackboard.com/" + "a".repeat(BlackboardUrl.MAX_URL_LENGTH)
        assertEquals(Problem.TOO_LONG, problemOf(long))
    }

    @Test
    fun `extracts link from typical browser share text`() {
        val shared = "Week 3 Lecture https://psbacademyedu.blackboard.com/ultra/courses/_1_1/outline"
        assertEquals(
            "https://psbacademyedu.blackboard.com/ultra/courses/_1_1/outline",
            BlackboardUrl.extractLink(shared),
        )
    }

    @Test
    fun `extracts first link and strips trailing punctuation`() {
        val shared = "See (https://psbacademyedu.blackboard.com/ultra). Also https://other.example"
        assertEquals("https://psbacademyedu.blackboard.com/ultra", BlackboardUrl.extractLink(shared))
    }

    @Test
    fun `returns null when shared text has no link`() {
        assertNull(BlackboardUrl.extractLink(null))
        assertNull(BlackboardUrl.extractLink("   "))
        assertNull(BlackboardUrl.extractLink("just some words"))
    }

    @Test
    fun `ignores links beyond the shared text scan limit`() {
        val shared = "x".repeat(BlackboardUrl.MAX_SHARED_TEXT_LENGTH) + " https://psbacademyedu.blackboard.com/"
        assertNull(BlackboardUrl.extractLink(shared))
    }
}
