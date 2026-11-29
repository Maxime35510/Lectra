package com.lectra.app.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BlackboardWebPolicyTest {
    private val policy = com.lectra.app.institution.TestInstitutions.PSB_POLICY

    @Test
    fun `allows only reviewed top-level hosts over https`() {
        assertEquals(
            BlackboardWebPolicy.Location.BLACKBOARD,
            policy.classify("https://psbacademyedu.blackboard.com/ultra/course"),
        )
        assertEquals(
            BlackboardWebPolicy.Location.COLLABORATE,
            policy.classify("https://au.bbcollab.com/collab/ui/session/playback/load/id"),
        )
        assertEquals(
            BlackboardWebPolicy.Location.COLLABORATE,
            policy.classify("https://au-lti.bbcollab.com/collab/ui/scheduler/recording"),
        )
        assertEquals(
            BlackboardWebPolicy.Location.SIGN_IN,
            policy.classify("https://login.microsoftonline.com/common/oauth2/authorize"),
        )
    }

    @Test
    fun `blocks cleartext credentials custom ports and lookalike hosts`() {
        val blocked = listOf(
            "http://psbacademyedu.blackboard.com/",
            "https://user:pass@psbacademyedu.blackboard.com/",
            "https://psbacademyedu.blackboard.com:8443/",
            "https://psbacademyedu.blackboard.com.evil.example/",
            "https://evil.login.microsoftonline.com/",
            "javascript:alert(1)",
            "file:///data/local/file",
        )
        blocked.forEach { url ->
            assertFalse(url, policy.isAllowedTopLevelNavigation(url))
        }
    }

    @Test
    fun `allows the exact institution and Microsoft hosts regardless of host case`() {
        assertTrue(
            policy.isAllowedTopLevelNavigation(
                "https://LOGIN.MICROSOFTONLINE.COM/common/",
            ),
        )
    }

    @Test
    fun `recognizes authenticated Learn routes without inspecting query data`() {
        assertTrue(
            policy.isAuthenticatedLearnPage(
                "https://psbacademyedu.blackboard.com/ultra/course?ignored=secret",
            ),
        )
        assertTrue(
            policy.isAuthenticatedLearnPage(
                "https://psbacademyedu.blackboard.com/ultra/stream",
            ),
        )
        assertFalse(
            policy.isAuthenticatedLearnPage(
                "https://psbacademyedu.blackboard.com/",
            ),
        )
        assertFalse(
            policy.isAuthenticatedLearnPage(
                "https://psbacademyedu.blackboard.com.evil.example/ultra/course",
            ),
        )
    }
}
