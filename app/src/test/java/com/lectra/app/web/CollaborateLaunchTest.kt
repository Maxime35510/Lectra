package com.lectra.app.web

import com.lectra.app.web.CollaborateLaunch.PageKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

/** Synthetic course IDs and parameters only. */
class CollaborateLaunchTest {
    private val psb = com.lectra.app.institution.TestInstitutions.PSB_POLICY

    @Test
    fun classifiesTheModulePages() {
        assertEquals(PageKind.LEARN_LAUNCH, CollaborateLaunch.kind("https://psbacademyedu.blackboard.com/ultra/courses/_111_1/outline/collab/launchRecordings", psb))
        assertEquals(PageKind.RECORDING_LIST, CollaborateLaunch.kind("https://au-lti.bbcollab.com/collab/ui/scheduler/recording", psb))
        assertEquals(PageKind.RECORDING_LIST, CollaborateLaunch.kind("https://au-lti.bbcollab.com/collab/ui/scheduler/recording?synthetic=1", psb))
        assertEquals(PageKind.OTHER, CollaborateLaunch.kind("https://au-lti.bbcollab.com/collab/ui/lti/launch", psb))
        assertEquals(PageKind.OTHER, CollaborateLaunch.kind("http://au-lti.bbcollab.com/collab/ui/scheduler/recording", psb))
        assertEquals(PageKind.OTHER, CollaborateLaunch.kind("https://evil.test/ultra/courses/_111_1/outline/collab/launchRecordings", psb))
        assertEquals(PageKind.OTHER, CollaborateLaunch.kind("https://au.bbcollab.com/collab/ui/session/playback", psb))
        assertEquals(PageKind.OTHER, CollaborateLaunch.kind(null, psb))
        assertEquals(PageKind.OTHER, CollaborateLaunch.kind("not a url", psb))
    }

    @Test
    fun readsTheCourseOfALaunchPage() {
        assertEquals("_111_1", CollaborateLaunch.launchCourse("https://psbacademyedu.blackboard.com/ultra/courses/_111_1/outline/collab/launchRecordings", psb))
        assertNull(CollaborateLaunch.launchCourse("https://psbacademyedu.blackboard.com/ultra/courses/_111_1/outline", psb))
        assertNull(CollaborateLaunch.launchCourse("https://evil.test/ultra/courses/_111_1/outline/collab/launchRecordings", psb))
        assertNull(CollaborateLaunch.launchCourse(null, psb))
    }

    @Test
    fun buildsLaunchUrlsForValidCourseIdsOnly() {
        assertEquals(
            "https://psbacademyedu.blackboard.com/ultra/courses/_111_1/outline/collab/launchRecordings",
            CollaborateLaunch.learnLaunchUrl(psb, "_111_1"),
        )
        assertThrows(IllegalArgumentException::class.java) { CollaborateLaunch.learnLaunchUrl(psb, "_111_1/../x") }
    }

    @Test
    fun readsTheRecordingIdOfAPlayerAddressOnly() {
        val id = "0123456789abcdef0123456789abcdef"
        assertEquals(id, CollaborateLaunch.playerRecordingId("https://au.bbcollab.com/collab/ui/session/playback/load/$id?authToken=synthetic", psb))
        assertEquals(id, CollaborateLaunch.playerRecordingId("https://au.bbcollab.com/collab/ui/session/playback/load/${id.uppercase()}", psb))
        assertNull(CollaborateLaunch.playerRecordingId("https://evil.test/collab/ui/session/playback/load/$id", psb))
        assertNull(CollaborateLaunch.playerRecordingId("http://au.bbcollab.com/collab/ui/session/playback/load/$id", psb))
        assertNull(CollaborateLaunch.playerRecordingId("https://au.bbcollab.com/collab/ui/session/playback", psb))
        assertEquals(true, CollaborateLaunch.isPlayerPage("https://au.bbcollab.com/collab/ui/session/playback", psb))
        assertEquals(false, CollaborateLaunch.isPlayerPage("https://au-lti.bbcollab.com/collab/ui/scheduler/recording", psb))
    }

    @Test
    fun looksForARecordingOnEveryPageWithCollaboratesOwnPager() {
        val id = "0123456789abcdef0123456789abcdef"
        val seek = CollaborateLaunch.seekScript(id)
        assertEquals(true, seek.contains("pagination.prevPage()") && seek.contains("pagination.nextPage()"))
        assertEquals(true, seek.contains("'absent'"))
        // Watch now looks on the other pages before it reports the recording missing.
        assertEquals(true, CollaborateLaunch.watchNowScript(id, click = false).contains("window.__lectraSeek"))
        assertThrows(IllegalArgumentException::class.java) { CollaborateLaunch.seekScript("x'); alert(1); ('") }
    }
}
