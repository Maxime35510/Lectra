package com.lectra.app.ui.main

import com.lectra.app.model.OutputSelection
import com.lectra.app.model.OutputType
import com.lectra.app.model.StorageDestination
import com.lectra.app.web.LectureLinks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MainViewModelTest {

    private val validUrl = "https://psbacademyedu.blackboard.com/ultra/courses/_1_1/outline"

    // Synthetic values only. Never put a real token in tests.
    private val fakeToken = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJ0ZXN0In0.c2lnbmF0dXJl"
    private val collabUrl =
        "https://au.bbcollab.com/collab/ui/session/playback/load/0123456789abcdef0123456789abcdef"

    @Test
    fun `defaults are transcript only, saved to phone, idle`() {
        val state = MainViewModel(linkHosts = { com.lectra.app.institution.TestInstitutions.PSB.linkHosts }).state.value
        assertEquals(OutputSelection(video = false, audio = false, transcript = true), state.outputs)
        assertEquals(StorageDestination.PHONE, state.destination)
        assertEquals(StatusMessage.IDLE, state.status)
        assertFalse(state.canDetect)
    }

    @Test
    fun `processing can never start in phase 1`() {
        val vm = MainViewModel(linkHosts = { com.lectra.app.institution.TestInstitutions.PSB.linkHosts })
        vm.onUrlChange(validUrl)
        vm.onDetectLecture()
        vm.onOutputToggled(OutputType.VIDEO)
        assertFalse(vm.state.value.canStartProcessing)
    }

    @Test
    fun `valid Blackboard url reports validity only, never a detected lecture`() {
        val vm = MainViewModel(linkHosts = { com.lectra.app.institution.TestInstitutions.PSB.linkHosts })
        vm.onUrlChange(validUrl)
        vm.onDetectLecture()
        val state = vm.state.value
        assertNull(state.urlProblem)
        assertEquals(StatusMessage.BLACKBOARD_LINK_VALID, state.status)
    }

    @Test
    fun `pasted Collaborate link loses its token immediately`() {
        val vm = MainViewModel(linkHosts = { com.lectra.app.institution.TestInstitutions.PSB.linkHosts })
        vm.onUrlChange("$collabUrl?authToken=$fakeToken")
        val state = vm.state.value
        assertEquals(collabUrl, state.urlInput)
        assertEquals(LinkNotice.ACCESS_TOKEN_REMOVED, state.linkNotice)
        assertFalse(state.toString().contains(fakeToken))
        assertEquals("$collabUrl?authToken=$fakeToken", vm.onDetectLecture())
        assertEquals(collabUrl, vm.onDetectLecture())
    }

    @Test
    fun `Collaborate link is recognised without claiming access`() {
        val vm = MainViewModel(linkHosts = { com.lectra.app.institution.TestInstitutions.PSB.linkHosts })
        vm.onUrlChange(collabUrl)
        vm.onDetectLecture()
        assertEquals(StatusMessage.COLLABORATE_RECORDING_RECOGNISED, vm.state.value.status)
        assertNull(vm.state.value.urlProblem)
    }

    @Test
    fun `shared Collaborate link is stored without its token`() {
        val vm = MainViewModel(linkHosts = { com.lectra.app.institution.TestInstitutions.PSB.linkHosts })
        vm.onSharedText("Recording $collabUrl?authToken=$fakeToken")
        val state = vm.state.value
        assertEquals(collabUrl, state.urlInput)
        assertEquals(LinkNotice.ACCESS_TOKEN_REMOVED, state.linkNotice)
        assertFalse(state.toString().contains(fakeToken))
    }

    @Test
    fun `rejected shared link is still redacted`() {
        val vm = MainViewModel(linkHosts = { com.lectra.app.institution.TestInstitutions.PSB.linkHosts })
        vm.onSharedText("https://us.bbcollab.com/collab/x?authToken=$fakeToken")
        val state = vm.state.value
        assertEquals(LectureLinks.Problem.WRONG_HOST, state.urlProblem)
        assertFalse(state.toString().contains(fakeToken))
    }

    @Test
    fun `invalid url shows the problem and keeps status idle`() {
        val vm = MainViewModel(linkHosts = { com.lectra.app.institution.TestInstitutions.PSB.linkHosts })
        vm.onUrlChange("http://psbacademyedu.blackboard.com/")
        vm.onDetectLecture()
        assertEquals(LectureLinks.Problem.NOT_HTTPS, vm.state.value.urlProblem)
        assertEquals(StatusMessage.IDLE, vm.state.value.status)
    }

    @Test
    fun `editing the url clears previous error and status`() {
        val vm = MainViewModel(linkHosts = { com.lectra.app.institution.TestInstitutions.PSB.linkHosts })
        vm.onUrlChange("nope")
        vm.onDetectLecture()
        vm.onUrlChange(validUrl)
        assertNull(vm.state.value.urlProblem)
        assertEquals(StatusMessage.IDLE, vm.state.value.status)
    }

    @Test
    fun `outputs are three independent checkboxes`() {
        val vm = MainViewModel(linkHosts = { com.lectra.app.institution.TestInstitutions.PSB.linkHosts })
        vm.onOutputToggled(OutputType.VIDEO)
        vm.onOutputToggled(OutputType.AUDIO)
        assertEquals(OutputSelection(video = true, audio = true, transcript = true), vm.state.value.outputs)
        vm.onOutputToggled(OutputType.TRANSCRIPT)
        assertEquals(OutputSelection(video = true, audio = true, transcript = false), vm.state.value.outputs)
    }

    @Test
    fun `outputs can become empty, which the UI reports`() {
        val vm = MainViewModel(linkHosts = { com.lectra.app.institution.TestInstitutions.PSB.linkHosts })
        vm.onOutputToggled(OutputType.TRANSCRIPT)
        assertTrue(vm.state.value.outputs.isEmpty)
    }

    @Test
    fun `destination selection is kept`() {
        val vm = MainViewModel(linkHosts = { com.lectra.app.institution.TestInstitutions.PSB.linkHosts })
        vm.onDestinationSelected(StorageDestination.PHONE_AND_DRIVE)
        assertEquals(StorageDestination.PHONE_AND_DRIVE, vm.state.value.destination)
        vm.onDestinationSelected(StorageDestination.GOOGLE_DRIVE)
        assertEquals(StorageDestination.GOOGLE_DRIVE, vm.state.value.destination)
        assertTrue(StorageDestination.PHONE_AND_DRIVE.usesGoogleDrive)
    }

    @Test
    fun `shared text fills the url field without starting detection`() {
        val vm = MainViewModel(linkHosts = { com.lectra.app.institution.TestInstitutions.PSB.linkHosts })
        vm.onSharedText("Lecture $validUrl")
        val state = vm.state.value
        assertEquals(validUrl, state.urlInput)
        assertEquals(LinkNotice.SHARED_LINK_RECEIVED, state.linkNotice)
        assertEquals(StatusMessage.IDLE, state.status)
        assertEquals(1, state.shareEventId)
    }

    @Test
    fun `shared link on another host is flagged immediately`() {
        val vm = MainViewModel(linkHosts = { com.lectra.app.institution.TestInstitutions.PSB.linkHosts })
        vm.onSharedText("https://example.com/video")
        assertEquals(LectureLinks.Problem.WRONG_HOST, vm.state.value.urlProblem)
    }

    @Test
    fun `shared text without link keeps the field and reports it`() {
        val vm = MainViewModel(linkHosts = { com.lectra.app.institution.TestInstitutions.PSB.linkHosts })
        vm.onUrlChange(validUrl)
        vm.onSharedText("no link here")
        assertEquals(validUrl, vm.state.value.urlInput)
        assertEquals(LinkNotice.SHARED_TEXT_WITHOUT_LINK, vm.state.value.linkNotice)
        assertEquals(1, vm.state.value.shareEventId)
    }
}
