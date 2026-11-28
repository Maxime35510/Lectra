package com.lectra.app.catalog

import com.lectra.app.catalog.ModulePageRead.Next
import com.lectra.app.web.CollaborateLaunch.PageKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModulePageReadTest {
    private val course = "_111_1"

    @Test
    fun previousModuleListIsNeverReadBeforeThisLaunchPage() {
        val read = ModulePageRead(course, startedAt = 0)
        // The WebView still shows the previous module's Collaborate list.
        assertEquals(Next.WAIT, read.onPage(PageKind.RECORDING_LIST, null, 1_000))
        assertEquals(Next.PROMOTE_FRAME, read.onPage(PageKind.LEARN_LAUNCH, course, 2_000))
        assertEquals(Next.READ_LIST, read.onPage(PageKind.RECORDING_LIST, null, 3_000))
    }

    @Test
    fun anotherCourseLaunchPageDoesNotCount() {
        val read = ModulePageRead(course, startedAt = 0)
        assertEquals(Next.WAIT, read.onPage(PageKind.LEARN_LAUNCH, "_222_1", 1_000))
        assertEquals(Next.WAIT, read.onPage(PageKind.RECORDING_LIST, null, 2_000))
    }

    @Test
    fun intermediateHopsKeepWaitingInsteadOfStopping() {
        // The defect seen on the phone: an LTI hop between Learn and the list ended the read.
        val read = ModulePageRead(course, startedAt = 0)
        read.onLaunchSeen(course)
        assertEquals(Next.WAIT, read.onPage(PageKind.OTHER, null, 1_000))
        assertEquals(Next.WAIT, read.onPage(PageKind.OTHER, null, 2_000))
        assertEquals(Next.READ_LIST, read.onPage(PageKind.RECORDING_LIST, null, 3_000))
    }

    @Test
    fun launchSeenFromNavigationCallbacks() {
        val read = ModulePageRead(course, startedAt = 0)
        read.onLaunchSeen("_222_1")
        assertFalse(read.sawLaunch)
        read.onLaunchSeen(course)
        assertTrue(read.sawLaunch)
    }

    @Test
    fun emptyListAcceptedOnlyAfterSeveralReads() {
        val read = ModulePageRead(course, startedAt = 0, maxEmptyReads = 3)
        assertFalse(read.onListRead(0))
        assertFalse(read.onListRead(0))
        assertTrue(read.onListRead(0))
        assertTrue(read.finished)
        // Finished: no second result.
        assertFalse(read.onListRead(4))
    }

    @Test
    fun nonEmptyListIsFinalAtOnce() {
        val read = ModulePageRead(course, startedAt = 0)
        assertTrue(read.onListRead(4))
        assertEquals(Next.WAIT, read.onPage(PageKind.RECORDING_LIST, null, 1_000))
    }

    @Test
    fun givesUpAfterTimeoutSoAModuleNeverStaysReading() {
        val read = ModulePageRead(course, startedAt = 0, timeoutMs = 45_000)
        assertEquals(Next.PROMOTE_FRAME, read.onPage(PageKind.LEARN_LAUNCH, course, 44_000))
        assertEquals(Next.GIVE_UP, read.onPage(PageKind.LEARN_LAUNCH, course, 45_001))
        assertTrue(read.finished)
        assertEquals(Next.WAIT, read.onPage(PageKind.RECORDING_LIST, null, 46_000))
    }
}
