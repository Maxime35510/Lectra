package com.lectra.app.ui.catalog

import androidx.lifecycle.ViewModel
import com.lectra.app.model.BlackboardCourse
import com.lectra.app.model.BlackboardRecording
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class BlackboardCatalogState(
    val courses: List<BlackboardCourse> = emptyList(),
    val selectedCourse: BlackboardCourse? = null,
    val recordings: List<BlackboardRecording> = emptyList(),
    val selectedRecording: BlackboardRecording? = null,
    val query: String = "",
    val loading: Boolean = true,
    val error: Boolean = false,
    val browserVisible: Boolean = false,
)

class BlackboardCatalogViewModel : ViewModel() {
    private val _state = MutableStateFlow(BlackboardCatalogState())
    val state: StateFlow<BlackboardCatalogState> = _state.asStateFlow()

    fun loading() = _state.update { it.copy(loading = true, error = false) }
    fun coursesLoaded(courses: List<BlackboardCourse>) = _state.update {
        it.copy(courses = courses.distinctBy(BlackboardCourse::id), loading = false, error = false)
    }
    fun selectCourse(course: BlackboardCourse) = _state.update {
        it.copy(selectedCourse = course, recordings = emptyList(), query = "", loading = true, error = false)
    }
    fun recordingsLoaded(recordings: List<BlackboardRecording>) = _state.update {
        it.copy(recordings = recordings.distinctBy(BlackboardRecording::id), loading = false, error = false)
    }
    fun selectRecording(recording: BlackboardRecording) = _state.update {
        it.copy(selectedRecording = recording)
    }
    fun showRecording(recording: BlackboardRecording) = _state.update {
        it.copy(selectedRecording = recording, browserVisible = true)
    }
    fun hideBrowser() = _state.update { it.copy(browserVisible = false) }
    fun showCourses() = _state.update {
        it.copy(selectedCourse = null, recordings = emptyList(), selectedRecording = null, query = "")
    }
    fun query(value: String) = _state.update { it.copy(query = value.take(120)) }
    fun error() = _state.update { it.copy(loading = false, error = true) }
}
