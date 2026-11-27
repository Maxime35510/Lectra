package com.lectra.app.ui.catalog

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.lectra.app.acquisition.AcquisitionEnvironment
import com.lectra.app.catalog.AccountKey
import com.lectra.app.catalog.CatalogSnapshot
import com.lectra.app.catalog.CatalogStore
import com.lectra.app.catalog.NewRecordings
import com.lectra.app.model.BlackboardCourse
import com.lectra.app.model.BlackboardRecording
import com.lectra.app.work.JobRecord
import com.lectra.app.work.JobRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class BlackboardCatalogState(
    /** Hashed key of the signed-in Blackboard account; null until the course list was read. */
    val accountKey: String? = null,
    val snapshot: CatalogSnapshot = CatalogSnapshot(),
    val jobs: List<JobRecord> = emptyList(),
    val expanded: Set<String> = emptySet(),
    val loadingCourses: Boolean = true,
    /** Module whose recordings the hidden page is reading. */
    val loadingModule: String? = null,
    /** Modules still to read for "Check all modules". */
    val scanQueue: List<String> = emptyList(),
    /** Module whose recording list is currently loaded in the page. */
    val webCourse: String? = null,
    val error: Boolean = false,
    val query: String = "",
    val browserVisible: Boolean = false,
    val openedRecording: BlackboardRecording? = null,
    /** Recording to open in the player once its module is loaded. */
    val pendingOpen: String? = null,
    val selection: Set<String> = emptySet(),
    /** Debug builds with the simulated provider switched on only: a fictitious module, never saved. */
    val simulated: Pair<BlackboardCourse, List<BlackboardRecording>>? = null,
) {
    val courses: List<BlackboardCourse> get() = snapshot.courses + listOfNotNull(simulated?.first)
    fun course(id: String?): BlackboardCourse? = courses.firstOrNull { it.id == id }
    fun isSimulated(courseId: String?): Boolean = courseId != null && simulated?.first?.id == courseId
    fun recordingsOf(courseId: String): List<BlackboardRecording> =
        if (isSimulated(courseId)) simulated!!.second else snapshot.recordings[courseId].orEmpty()
    fun recordingCount(courseId: String): Int? = if (isSimulated(courseId)) simulated!!.second.size else snapshot.recordingCount(courseId)
    fun recording(id: String): BlackboardRecording? =
        (snapshot.recordings.values.flatten() + simulated?.second.orEmpty()).firstOrNull { it.id == id }
    val busy: Boolean get() = loadingCourses || loadingModule != null
}

/**
 * Courses tab: a local, per-account cache of the Blackboard catalog read
 * through Blackboard's own pages (no unofficial API), with NEW detection.
 */
class BlackboardCatalogViewModel(application: Application) : AndroidViewModel(application) {
    private val store = CatalogStore(application)
    private val _state = MutableStateFlow(BlackboardCatalogState())
    val state: StateFlow<BlackboardCatalogState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            // Show the last account's cached catalog at once; the page refresh confirms the account.
            val cached = withContext(Dispatchers.IO) {
                store.deleteUnidentified()
                store.lastAccount()?.let { it to store.load(it) }
            }
            if (cached != null && _state.value.accountKey == null) {
                _state.update { it.copy(accountKey = cached.first, snapshot = cached.second) }
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            val simulated = AcquisitionEnvironment.simulated(application)?.catalog(application)
            if (simulated != null) _state.update { it.copy(simulated = simulated) }
        }
        viewModelScope.launch {
            JobRepository.get(application).jobs.collect { jobs -> _state.update { it.copy(jobs = jobs) } }
        }
    }

    fun loadingCourses() = _state.update { it.copy(loadingCourses = true, error = false) }

    /** Course list read from "My Courses". [identity] (Blackboard user ID) separates accounts and is only hashed. */
    fun coursesLoaded(courses: List<BlackboardCourse>, identity: String?) {
        val key = AccountKey.of(identity)
        viewModelScope.launch {
            val current = _state.value
            val stored = if (current.accountKey != key && AccountKey.isKnown(key)) withContext(Dispatchers.IO) { store.load(key) } else null
            val base = AccountKey.baseSnapshot(current.accountKey, current.snapshot, key) { stored ?: com.lectra.app.catalog.CatalogSnapshot() }
            val snapshot = NewRecordings.applyCourses(base, courses, System.currentTimeMillis())
            _state.update {
                it.copy(
                    accountKey = key, snapshot = snapshot, loadingCourses = false, error = false,
                    expanded = if (it.accountKey == key) it.expanded else emptySet(),
                    selection = if (it.accountKey == key) it.selection else emptySet(),
                )
            }
            persist()
        }
    }

    fun moduleRequested(courseId: String) = _state.update { it.copy(loadingModule = courseId, webCourse = courseId, error = false) }

    fun recordingsLoaded(courseId: String, recordings: List<BlackboardRecording>) {
        _state.update {
            it.copy(
                snapshot = NewRecordings.applyScan(it.snapshot, courseId, recordings, System.currentTimeMillis()),
                loadingModule = null, webCourse = courseId, error = false,
            )
        }
        persist()
    }

    fun error() = _state.update { it.copy(loadingCourses = false, loadingModule = null, scanQueue = emptyList(), error = true) }

    /** Returns true when the module has never been read (or is stale) and should be loaded now. */
    fun toggleExpanded(courseId: String): Boolean {
        val s = _state.value
        val open = courseId !in s.expanded
        _state.update { it.copy(expanded = if (open) it.expanded + courseId else it.expanded - courseId) }
        // The simulated module is local: it never loads a Blackboard page.
        if (s.isSimulated(courseId)) return false
        val scanned = s.snapshot.scannedAt[courseId]
        return open && (scanned == null || System.currentTimeMillis() - scanned > STALE_MS)
    }

    /** Refresh: the course list, then every module that is open. */
    fun refreshAll() = _state.update {
        it.copy(loadingCourses = true, error = false, scanQueue = it.expanded.filter { id -> it.course(id) != null && !it.isSimulated(id) })
    }

    /** Reads [courseId] after the page currently loading. */
    fun enqueueScan(courseId: String) = _state.update {
        if (courseId in it.scanQueue) it else it.copy(scanQueue = it.scanQueue + courseId)
    }

    /** "Check all modules": reads every module one after the other. */
    fun scanAll() = _state.update { it.copy(scanQueue = it.snapshot.courses.map(BlackboardCourse::id)) }

    /** Next module to read for "Check all modules", removed from the queue. */
    fun takeNextScan(): String? {
        val next = _state.value.scanQueue.firstOrNull() ?: return null
        _state.update { it.copy(scanQueue = it.scanQueue.drop(1)) }
        return next
    }

    fun query(value: String) = _state.update { it.copy(query = value.take(120)) }

    fun toggleSelection(id: String) = _state.update {
        it.copy(selection = if (id in it.selection) it.selection - id else it.selection + id)
    }

    fun clearSelection() = _state.update { it.copy(selection = emptySet()) }

    fun requestOpen(recording: BlackboardRecording) = _state.update { it.copy(pendingOpen = recording.id) }
    fun consumePendingOpen(): String? = _state.value.pendingOpen.also { _state.update { it.copy(pendingOpen = null) } }

    fun showRecording(recording: BlackboardRecording) {
        _state.update { it.copy(openedRecording = recording, browserVisible = true) }
        markSeen(listOf(recording.id))
    }

    fun hideBrowser() = _state.update { it.copy(browserVisible = false) }

    fun markSeen(ids: Collection<String>) {
        if (ids.none { it in _state.value.snapshot.newIds }) return
        _state.update { it.copy(snapshot = NewRecordings.markSeen(it.snapshot, ids)) }
        persist()
    }

    private fun persist() {
        val s = _state.value
        val key = s.accountKey ?: return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                store.save(key, s.snapshot)
                store.setLastAccount(key)
            }
        }
    }

    private companion object {
        const val STALE_MS = 15 * 60 * 1000L
    }
}
