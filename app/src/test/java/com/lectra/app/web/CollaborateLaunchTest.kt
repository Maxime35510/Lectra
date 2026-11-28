package com.lectra.app.web

import com.lectra.app.web.CollaborateLaunch.PageKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

/** Synthetic course IDs and parameters only. */
class CollaborateLaunchTest {
    @Test
    fun classifiesTheModulePages() {
        assertEquals(PageKind.LEARN_LAUNCH, CollaborateLaunch.kind("https://psbacademyedu.blackboard.com/ultra/courses/_111_1/outline/collab/launchRecordings"))
        assertEquals(PageKind.RECORDING_LIST, CollaborateLaunch.kind("https://au-lti.bbcollab.com/collab/ui/scheduler/recording"))
        assertEquals(PageKind.RECORDING_LIST, CollaborateLaunch.kind("https://au-lti.bbcollab.com/collab/ui/scheduler/recording?synthetic=1"))
        assertEquals(PageKind.OTHER, CollaborateLaunch.kind("https://au-lti.bbcollab.com/collab/ui/lti/launch"))
        assertEquals(PageKind.OTHER, CollaborateLaunch.kind("http://au-lti.bbcollab.com/collab/ui/scheduler/recording"))
        assertEquals(PageKind.OTHER, CollaborateLaunch.kind("https://evil.test/ultra/courses/_111_1/outline/collab/launchRecordings"))
        assertEquals(PageKind.OTHER, CollaborateLaunch.kind("https://au.bbcollab.com/collab/ui/session/playback"))
        assertEquals(PageKind.OTHER, CollaborateLaunch.kind(null))
        assertEquals(PageKind.OTHER, CollaborateLaunch.kind("not a url"))
    }

    @Test
    fun readsTheCourseOfALaunchPage() {
        assertEquals("_111_1", CollaborateLaunch.launchCourse("https://psbacademyedu.blackboard.com/ultra/courses/_111_1/outline/collab/launchRecordings"))
        assertNull(CollaborateLaunch.launchCourse("https://psbacademyedu.blackboard.com/ultra/courses/_111_1/outline"))
        assertNull(CollaborateLaunch.launchCourse("https://evil.test/ultra/courses/_111_1/outline/collab/launchRecordings"))
        assertNull(CollaborateLaunch.launchCourse(null))
    }

    @Test
    fun buildsLaunchUrlsForValidCourseIdsOnly() {
        assertEquals(
            "https://psbacademyedu.blackboard.com/ultra/courses/_111_1/outline/collab/launchRecordings",
            CollaborateLaunch.learnLaunchUrl("_111_1"),
        )
        assertThrows(IllegalArgumentException::class.java) { CollaborateLaunch.learnLaunchUrl("_111_1/../x") }
    }

    @Test
    fun readsTheRecordingIdOfAPlayerAddressOnly() {
        val id = "0123456789abcdef0123456789abcdef"
        assertEquals(id, CollaborateLaunch.playerRecordingId("https://au.bbcollab.com/collab/ui/session/playback/load/$id?authToken=synthetic"))
        assertEquals(id, CollaborateLaunch.playerRecordingId("https://au.bbcollab.com/collab/ui/session/playback/load/${id.uppercase()}"))
        assertNull(CollaborateLaunch.playerRecordingId("https://evil.test/collab/ui/session/playback/load/$id"))
        assertNull(CollaborateLaunch.playerRecordingId("http://au.bbcollab.com/collab/ui/session/playback/load/$id"))
        assertNull(CollaborateLaunch.playerRecordingId("https://au.bbcollab.com/collab/ui/session/playback"))
        assertEquals(true, CollaborateLaunch.isPlayerPage("https://au.bbcollab.com/collab/ui/session/playback"))
        assertEquals(false, CollaborateLaunch.isPlayerPage("https://au-lti.bbcollab.com/collab/ui/scheduler/recording"))
    }
}
