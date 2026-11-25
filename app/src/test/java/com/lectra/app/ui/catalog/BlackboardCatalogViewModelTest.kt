package com.lectra.app.ui.catalog

import com.lectra.app.model.Availability
import com.lectra.app.model.BlackboardCourse
import com.lectra.app.model.BlackboardRecording
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BlackboardCatalogViewModelTest {
    // Synthetic data only. No real course, recording or token.
    private val course = BlackboardCourse("_1_1", "Test course")
    private fun recording(id: String) = BlackboardRecording(
        id = id,
        courseId = course.id,
        courseName = course.name,
        title = "Lecture $id",
        date = "1/1/26",
        duration = "01:00:00",
        captions = Availability.UNAVAILABLE,
        authorizedDownload = Availability.UNKNOWN,
        sourcePath = "/ultra/courses/${course.id}/outline/collab/launchRecordings",
    )

    @Test
    fun `starts loading with nothing selected`() {
        val state = BlackboardCatalogViewModel().state.value
        assertTrue(state.loading)
        assertNull(state.selectedCourse)
        assertFalse(state.browserVisible)
    }

    @Test
    fun `duplicate courses and recordings are removed`() {
        val model = BlackboardCatalogViewModel()
        model.coursesLoaded(listOf(course, course))
        assertEquals(1, model.state.value.courses.size)
        model.recordingsLoaded(listOf(recording("a".repeat(32)), recording("a".repeat(32))))
        assertEquals(1, model.state.value.recordings.size)
        assertFalse(model.state.value.loading)
    }

    @Test
    fun `selecting a course clears previous recordings and query`() {
        val model = BlackboardCatalogViewModel()
        model.recordingsLoaded(listOf(recording("b".repeat(32))))
        model.query("old")
        model.selectCourse(course)
        val state = model.state.value
        assertEquals(course, state.selectedCourse)
        assertTrue(state.recordings.isEmpty())
        assertEquals("", state.query)
        assertTrue(state.loading)
    }

    @Test
    fun `search query is bounded`() {
        val model = BlackboardCatalogViewModel()
        model.query("x".repeat(500))
        assertEquals(120, model.state.value.query.length)
    }

    @Test
    fun `opening and hiding the player keeps the selected recording`() {
        val model = BlackboardCatalogViewModel()
        val item = recording("c".repeat(32))
        model.showRecording(item)
        assertTrue(model.state.value.browserVisible)
        model.hideBrowser()
        assertFalse(model.state.value.browserVisible)
        assertEquals(item, model.state.value.selectedRecording)
    }

    @Test
    fun `returning to courses clears module selection`() {
        val model = BlackboardCatalogViewModel()
        model.selectCourse(course)
        model.selectRecording(recording("d".repeat(32)))
        model.showCourses()
        assertNull(model.state.value.selectedCourse)
        assertNull(model.state.value.selectedRecording)
    }
}
