package com.lectra.app.ui.main

import com.lectra.app.model.OutputSelection
import com.lectra.app.model.OutputType
import com.lectra.app.model.ProcessingMode
import com.lectra.app.model.StorageDestination
import com.lectra.app.web.BlackboardUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MainViewModelTest {

    private val validUrl = "https://psbacademyedu.blackboard.com/ultra/courses/_1_1/outline"

    @Test
    fun `defaults are Quick Study, transcript only, saved to phone, idle`() {
        val state = MainViewModel().state.value
        assertEquals(ProcessingMode.QUICK_STUDY, state.mode)
        assertEquals(OutputSelection.QUICK_STUDY, state.outputs)
        assertEquals(StorageDestination.PHONE, state.destination)
        assertEquals(StatusMessage.IDLE, state.status)
        assertFalse(state.canDetect)
    }

    @Test
    fun `processing can never start in phase 1`() {
        val vm = MainViewModel()
        vm.onUrlChange(validUrl)
        vm.onDetectLecture()
        vm.onModeSelected(ProcessingMode.FULL_ARCHIVE)
        assertFalse(vm.state.value.canStartProcessing)
    }

    @Test
    fun `valid url reports that detection is not implemented, never a detected lecture`() {
        val vm = MainViewModel()
        vm.onUrlChange(validUrl)
        vm.onDetectLecture()
        val state = vm.state.value
        assertNull(state.urlProblem)
        assertEquals(StatusMessage.URL_VALID_DETECTION_NOT_IMPLEMENTED, state.status)
    }

    @Test
    fun `invalid url shows the problem and keeps status idle`() {
        val vm = MainViewModel()
        vm.onUrlChange("http://psbacademyedu.blackboard.com/")
        vm.onDetectLecture()
        assertEquals(BlackboardUrl.Problem.NOT_HTTPS, vm.state.value.urlProblem)
        assertEquals(StatusMessage.IDLE, vm.state.value.status)
    }

    @Test
    fun `editing the url clears previous error and status`() {
        val vm = MainViewModel()
        vm.onUrlChange("nope")
        vm.onDetectLecture()
        vm.onUrlChange(validUrl)
        assertNull(vm.state.value.urlProblem)
        assertEquals(StatusMessage.IDLE, vm.state.value.status)
    }

    @Test
    fun `fixed modes lock outputs and ignore toggles`() {
        val vm = MainViewModel()
        vm.onOutputToggled(OutputType.VIDEO)
        assertEquals(OutputSelection.QUICK_STUDY, vm.state.value.outputs)

        vm.onModeSelected(ProcessingMode.FULL_ARCHIVE)
        assertEquals(OutputSelection.FULL_ARCHIVE, vm.state.value.outputs)
        assertFalse(vm.state.value.outputsEditable)
    }

    @Test
    fun `custom mode toggles outputs and remembers them across mode changes`() {
        val vm = MainViewModel()
        vm.onModeSelected(ProcessingMode.CUSTOM)
        assertTrue(vm.state.value.outputsEditable)
        vm.onOutputToggled(OutputType.AUDIO)
        val expected = OutputSelection(video = false, audio = true, transcript = true)
        assertEquals(expected, vm.state.value.outputs)

        vm.onModeSelected(ProcessingMode.QUICK_STUDY)
        vm.onModeSelected(ProcessingMode.CUSTOM)
        assertEquals(expected, vm.state.value.outputs)
    }

    @Test
    fun `custom mode can become empty, which the UI reports`() {
        val vm = MainViewModel()
        vm.onModeSelected(ProcessingMode.CUSTOM)
        vm.onOutputToggled(OutputType.TRANSCRIPT)
        assertTrue(vm.state.value.outputs.isEmpty)
    }

    @Test
    fun `destination selection is stored`() {
        val vm = MainViewModel()
        vm.onDestinationSelected(StorageDestination.PHONE_AND_DRIVE)
        assertEquals(StorageDestination.PHONE_AND_DRIVE, vm.state.value.destination)
        assertTrue(vm.state.value.destination.usesGoogleDrive)
    }

    @Test
    fun `shared text fills the url field without starting detection`() {
        val vm = MainViewModel()
        vm.onSharedText("Lecture $validUrl")
        val state = vm.state.value
        assertEquals(validUrl, state.urlInput)
        assertEquals(ShareNotice.LINK_RECEIVED, state.shareNotice)
        assertEquals(StatusMessage.IDLE, state.status)
        assertEquals(1, state.shareEventId)
    }

    @Test
    fun `shared link on another host is flagged immediately`() {
        val vm = MainViewModel()
        vm.onSharedText("https://example.com/video")
        assertEquals(BlackboardUrl.Problem.WRONG_HOST, vm.state.value.urlProblem)
    }

    @Test
    fun `shared text without link keeps the field and reports it`() {
        val vm = MainViewModel()
        vm.onUrlChange(validUrl)
        vm.onSharedText("no link here")
        assertEquals(validUrl, vm.state.value.urlInput)
        assertEquals(ShareNotice.NO_LINK_FOUND, vm.state.value.shareNotice)
        assertEquals(1, vm.state.value.shareEventId)
    }
}
