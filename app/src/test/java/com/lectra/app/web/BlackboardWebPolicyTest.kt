package com.lectra.app.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BlackboardWebPolicyTest {
    @Test
    fun `allows only reviewed top-level hosts over https`() {
        assertEquals(
            BlackboardWebPolicy.Location.BLACKBOARD,
            BlackboardWebPolicy.classify("https://psbacademyedu.blackboard.com/ultra/course"),
        )
        assertEquals(
            BlackboardWebPolicy.Location.COLLABORATE,
            BlackboardWebPolicy.classify("https://au.bbcollab.com/collab/ui/session/playback/load/id"),
        )
        assertEquals(
            BlackboardWebPolicy.Location.COLLABORATE,
            BlackboardWebPolicy.classify("https://au-lti.bbcollab.com/collab/ui/scheduler/recording"),
        )
        assertEquals(
            BlackboardWebPolicy.Location.MICROSOFT_AUTHENTICATION,
            BlackboardWebPolicy.classify("https://login.microsoftonline.com/common/oauth2/authorize"),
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
            assertFalse(url, BlackboardWebPolicy.isAllowedTopLevelNavigation(url))
        }
    }

    @Test
    fun `allows the exact institution and Microsoft hosts regardless of host case`() {
        assertTrue(
            BlackboardWebPolicy.isAllowedTopLevelNavigation(
                "https://LOGIN.MICROSOFTONLINE.COM/common/",
            ),
        )
    }

    @Test
    fun `recognizes authenticated Learn routes without inspecting query data`() {
        assertTrue(
            BlackboardWebPolicy.isAuthenticatedLearnPage(
                "https://psbacademyedu.blackboard.com/ultra/course?ignored=secret",
            ),
        )
        assertTrue(
            BlackboardWebPolicy.isAuthenticatedLearnPage(
                "https://psbacademyedu.blackboard.com/ultra/stream",
            ),
        )
        assertFalse(
            BlackboardWebPolicy.isAuthenticatedLearnPage(
                "https://psbacademyedu.blackboard.com/",
            ),
        )
        assertFalse(
            BlackboardWebPolicy.isAuthenticatedLearnPage(
                "https://psbacademyedu.blackboard.com.evil.example/ultra/course",
            ),
        )
    }
}
