package com.lectra.app.institution

import com.lectra.app.institution.InstitutionUrl.Problem
import com.lectra.app.institution.InstitutionUrl.Result
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Security tests of the Blackboard address a student types. Synthetic values only. */
class InstitutionUrlTest {
    private fun problem(input: String, allowTest: Boolean = false) = (InstitutionUrl.validate(input, allowTest) as? Result.Invalid)?.problem
    private fun valid(input: String, allowTest: Boolean = false) = InstitutionUrl.validate(input, allowTest) as Result.Valid

    @Test
    fun acceptsTheHomeAndALoginPage() {
        assertEquals(Result.Valid("psbacademyedu.blackboard.com", "/", removedParameters = false, pathDropped = false), InstitutionUrl.validate("https://psbacademyedu.blackboard.com"))
        assertEquals("/webapps/login/", valid("https://learn.university.edu/webapps/login/").entryPath)
        assertEquals("/ultra", valid("https://learn.university.edu/ultra").entryPath)
    }

    @Test
    fun aBareHostMeansHttpsAndCaseIsNormalised() {
        val v = valid("  PSBAcademyEdu.Blackboard.com.  ")
        assertEquals("psbacademyedu.blackboard.com", v.host)
        assertEquals("/", v.entryPath)
    }

    @Test
    fun temporaryAuthenticationParametersAreNeverKept() {
        val v = valid("https://learn.university.edu/webapps/login/?ticket=ST-SYNTHETIC&SAMLRequest=synthetic#fragment")
        assertEquals("learn.university.edu", v.host)
        assertEquals("/webapps/login/", v.entryPath)
        assertTrue(v.removedParameters)
        assertFalse(v.toString().contains("SYNTHETIC"))
        assertFalse(v.toString().contains("SAMLRequest"))
    }

    @Test
    fun aPathThatMayHoldTemporaryDataIsDropped() {
        val long = valid("https://learn.university.edu/auth/" + "a1B2".repeat(12))
        assertEquals("/", long.entryPath)
        assertTrue(long.pathDropped)
        assertEquals("/", valid("https://learn.university.edu/a/../b").entryPath)
        assertEquals("/", valid("https://learn.university.edu/a%2F..%2Fb").entryPath)
        assertEquals("/", valid("https://learn.university.edu//double").entryPath)
        assertEquals("/", valid("https://learn.university.edu/" + "a/".repeat(90)).entryPath)
    }

    @Test
    fun onlyHttpsOnTheDefaultPort() {
        assertEquals(Problem.NOT_HTTPS, problem("http://learn.university.edu/"))
        assertEquals(Problem.NOT_HTTPS, problem("ftp://learn.university.edu/"))
        assertEquals(Problem.NOT_HTTPS, problem("javascript:alert(1)"))
        assertEquals(Problem.NOT_HTTPS, problem("intent://learn.university.edu/#Intent;end"))
        assertEquals(Problem.NOT_HTTPS, problem("file:///data/data/com.lectra.app/files"))
        assertTrue(problem("data:text/html,<script>1</script>") in setOf(Problem.NOT_HTTPS, Problem.MALFORMED))
        assertEquals(Problem.CUSTOM_PORT, problem("https://learn.university.edu:8443/"))
        assertEquals("learn.university.edu", valid("https://learn.university.edu:443/").host)
    }

    @Test
    fun credentialsInTheAddressAreRefused() {
        assertEquals(Problem.HAS_CREDENTIALS, problem("https://student:secret@learn.university.edu/"))
        assertEquals(Problem.HAS_CREDENTIALS, problem("https://learn.university.edu@evil.example/"))
    }

    @Test
    fun ipAddressesLocalAndLookalikeNamesAreRefused() {
        listOf(
            "https://192.168.1.10/",
            "https://127.0.0.1/",
            "https://[::1]/",
            "https://localhost/",
            "https://intranet/",
            "https://xn--psbacadmyedu-hbb.blackboard.com/",
            "https://psbacadémyedu.blackboard.com/",
            "https://learn_university.edu/",
            "https://-learn.university.edu/",
        ).forEach { assertTrue(it, problem(it) in setOf(Problem.INVALID_HOST, Problem.MALFORMED)) }
    }

    @Test
    fun reservedDomainsAreOnlyForDebugFixtures() {
        assertEquals(Problem.RESERVED_HOST, problem("https://learn.northwind.test/"))
        assertEquals(Problem.RESERVED_HOST, problem("https://learn.northwind.example/"))
        assertEquals(Problem.RESERVED_HOST, problem("https://blackboard.campus.local/"))
        assertEquals(Problem.RESERVED_HOST, problem("https://bb.corp.internal/"))
        assertEquals("learn.northwind.test", valid("https://learn.northwind.test/", allowTest = true).host)
        // Even debug fixtures never use local names.
        assertEquals(Problem.RESERVED_HOST, problem("https://bb.campus.local/", allowTest = true))
    }

    @Test
    fun signInCollaborateAndBlackboardCompanySitesAreNotALearnSite() {
        listOf(
            "https://login.microsoftonline.com/",
            "https://accounts.google.com/",
            "https://au.bbcollab.com/collab/ui/session/playback/load/0123456789abcdef0123456789abcdef",
            "https://bbcollab.com/",
            "https://www.blackboard.com/",
            "https://blackboard.com/",
            "https://help.blackboard.com/Learn",
            "https://www.anthology.com/",
        ).forEach { assertEquals(it, Problem.NOT_A_LEARN_HOST, problem(it)) }
    }

    @Test
    fun malformedAndOversizedInputIsRefused() {
        assertEquals(Problem.EMPTY, problem("   "))
        assertEquals(Problem.TOO_LONG, problem("https://learn.university.edu/" + "a".repeat(InstitutionUrl.MAX_INPUT_LENGTH)))
        assertEquals(Problem.MALFORMED, problem("https://learn.university.edu/ space"))
        assertEquals(Problem.MALFORMED, problem("https://learn.university.edu/\u0000"))
        assertEquals(Problem.MALFORMED, problem("https:///no-host"))
    }

    @Test
    fun signInHostsAreValidatedForOneInstitution() {
        assertEquals("sso.university.edu", InstitutionUrl.validSignInHost("SSO.University.edu", "learn.university.edu"))
        assertEquals("login.microsoftonline.com", InstitutionUrl.validSignInHost("login.microsoftonline.com", "learn.university.edu"))
        assertNull(InstitutionUrl.validSignInHost("learn.university.edu", "learn.university.edu"))
        assertNull(InstitutionUrl.validSignInHost("au.bbcollab.com", "learn.university.edu"))
        assertNull(InstitutionUrl.validSignInHost("www.blackboard.com", "learn.university.edu"))
        assertNull(InstitutionUrl.validSignInHost("10.0.0.1", "learn.university.edu"))
        assertNull(InstitutionUrl.validSignInHost("xn--80ak6aa92e.com", "learn.university.edu"))
        assertNull(InstitutionUrl.validSignInHost("sso.university.test", "learn.university.edu"))
        assertNull(InstitutionUrl.validSignInHost(null, "learn.university.edu"))
    }
}
