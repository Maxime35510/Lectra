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
import com.lectra.app.catalog.CatalogSync
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class BlackboardCatalogState(
    /** The active institution: Courses shows only its catalog, read in its own WebView profile. */
    val institution: com.lectra.app.institution.Institution? = null,
    /** Hashed key of the signed-in Blackboard account; null until the course list was read. */
    val accountKey: String? = null,
    val snapshot: CatalogSnapshot = CatalogSnapshot(),
    val jobs: List<JobRecord> = emptyList(),
    /** The institution's personal-use authorization and the student's confirmations for this account (Phase 7.6). */
    val access: com.lectra.app.acquisition.InstitutionAccess = com.lectra.app.acquisition.InstitutionAccess.NONE,
    /** Open modules, saved per account so they stay open across tabs and restarts. */
    val expanded: Set<String> = emptySet(),
    /** Reading the module list in the background (the saved catalog stays visible). */
    val loadingCourses: Boolean = false,
    /** The current read was asked by the student (pull or Refresh): shows the pull indicator. */
    val manualRefresh: Boolean = false,
    /** The phone has no validated internet connection: the saved catalog is shown as is. */
    val offline: Boolean = false,
    /** First visible item and offset of the list, kept while another tab is shown. */
    val scrollIndex: Int = 0,
    val scrollOffset: Int = 0,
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
 * Courses tab: a local, per-institution and per-account cache of the
 * Blackboard catalog read through Blackboard's own pages (no unofficial API),
 * with NEW detection. When the active institution changes, the catalog of the
 * new one is shown; nothing of the previous institution's catalog is kept in
 * the state.
 */
class BlackboardCatalogViewModel(application: Application) : AndroidViewModel(application) {
    /** Store of the active institution; null while no institution is chosen. */
    private var store: CatalogStore? = null
    private val _state = MutableStateFlow(BlackboardCatalogState())
    val state: StateFlow<BlackboardCatalogState> = _state.asStateFlow()

    /** Completed once the saved catalog of the active institution was read from disk (or found absent). */
    private var cacheReady = CompletableDeferred<Unit>()
    private var coursesAttemptAt: Long? = null
    private val moduleAttemptAt = mutableMapOf<String, Long>()
    private val persistLock = Mutex()

    init {
        viewModelScope.launch {
            com.lectra.app.institution.InstitutionManager.ensureLoaded(application)
            com.lectra.app.institution.InstitutionManager.state.collect { registry ->
                val active = registry?.active
                val current = _state.value.institution
                if (active?.id == current?.id && active?.learnHost == current?.learnHost) {
                    // Same institution and site (renamed, platform recorded): keep its catalog.
                    if (active != current) _state.update { it.copy(institution = active) }
                } else {
                    switchTo(active)
                }
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            val simulated = AcquisitionEnvironment.simulated(application)?.catalog(application)
            if (simulated != null) _state.update { it.copy(simulated = simulated) }
        }
        viewModelScope.launch {
            JobRepository.get(application).jobs.collect { jobs -> _state.update { it.copy(jobs = jobs) } }
        }
        viewModelScope.launch {
            // Recomputed when the institution or account changes, or a confirmation is saved or withdrawn.
            // Only the active institution's own written authorization can apply (never inherited).
            kotlinx.coroutines.flow.combine(
                com.lectra.app.acquisition.PersonalUseStore.changes,
                _state.map { it.institution to it.accountKey }.distinctUntilChanged(),
            ) { _, pair -> pair }.collect { (institution, key) ->
                val access = withContext(Dispatchers.IO) {
                    com.lectra.app.acquisition.PersonalUseStore.access(
                        application,
                        com.lectra.app.acquisition.InstitutionPolicies.forInstitution(institution),
                        key,
                    )
                }
                if (_state.value.institution?.id == institution?.id) _state.update { it.copy(access = access) }
            }
        }
    }

    /** Shows [institution]'s own saved catalog (last account) at once; a later read confirms the account. */
    private suspend fun switchTo(institution: com.lectra.app.institution.Institution?) {
        val ready = CompletableDeferred<Unit>()
        cacheReady = ready
        coursesAttemptAt = null
        moduleAttemptAt.clear()
        val app = getApplication<Application>()
        val next = institution?.let { CatalogStore(app, it.id) }
        store = next
        _state.update {
            BlackboardCatalogState(institution = institution, jobs = it.jobs, simulated = it.simulated)
        }
        val cached = next?.let { s ->
            withContext(Dispatchers.IO) {
                s.deleteUnidentified()
                s.lastAccount()?.let { Triple(it, s.load(it), s.loadExpanded(it)) }
            }
        }
        if (cached != null && store === next && _state.value.accountKey == null) {
            _state.update { it.copy(accountKey = cached.first, snapshot = cached.second, expanded = cached.third) }
        }
        CatalogPerf.event("saved catalog ready: ${_state.value.snapshot.courses.size} modules")
        ready.complete(Unit)
    }

    fun loadingCourses() {
        CatalogPerf.start("courses")
        coursesAttemptAt = System.currentTimeMillis()
        _state.update { it.copy(loadingCourses = true, error = false) }
    }

    /**
     * Courses became visible: decides, after the saved catalog is loaded,
     * whether the module list must be read again ([CatalogSync]). Returns
     * true when the caller must start the read. Opening the tab again does
     * not trigger a read while the saved list is recent.
     */
    suspend fun onCoursesShown(online: Boolean): Boolean {
        cacheReady.await()
        val s = _state.value
        val decision = CatalogSync.courses(s.snapshot.coursesRefreshedAt, coursesAttemptAt, System.currentTimeMillis(), online)
        _state.update { it.copy(offline = !online) }
        CatalogPerf.event("Courses shown: ${s.snapshot.courses.size} saved modules; automatic read=${decision.read} (${decision.reason})")
        return decision.read && !s.busy
    }

    fun setOffline(offline: Boolean) = _state.update { it.copy(offline = offline) }

    /**
     * Courses left the screen (another tab, or recreated): its hidden page is
     * destroyed, so a read in progress stops. That is not a failure: the saved
     * catalog stays, nothing is left "busy", and the next showing may read again.
     */
    fun onScreenDisposed() {
        val s = _state.value
        if (s.loadingCourses) coursesAttemptAt = null
        s.loadingModule?.let { moduleAttemptAt.remove(it) }
        if (s.busy) CatalogPerf.event("read interrupted: Courses left the screen")
        _state.update { it.copy(loadingCourses = false, loadingModule = null, scanQueue = emptyList(), manualRefresh = false, webCourse = null) }
    }

    fun saveScroll(index: Int, offset: Int) = _state.update { it.copy(scrollIndex = index, scrollOffset = offset) }

    /**
     * Course list read from "My Courses" of [institutionId]. [identity]
     * (Blackboard user ID) separates accounts and is only hashed. A result for
     * an institution that is no longer active is dropped.
     */
    fun coursesLoaded(institutionId: String, courses: List<BlackboardCourse>, identity: String?) {
        CatalogPerf.end("courses", "courses list read (${courses.size} modules)")
        if (_state.value.institution?.id != institutionId) return
        val key = AccountKey.of(identity)
        val target = store ?: return
        viewModelScope.launch {
            val current = _state.value
            val stored = if (current.accountKey != key && AccountKey.isKnown(key)) withContext(Dispatchers.IO) { target.load(key) } else null
            if (store !== target || _state.value.institution?.id != institutionId) return@launch
            val base = AccountKey.baseSnapshot(current.accountKey, current.snapshot, key) { stored ?: com.lectra.app.catalog.CatalogSnapshot() }
            val snapshot = NewRecordings.applyCourses(base, courses, System.currentTimeMillis())
            _state.update {
                it.copy(
                    accountKey = key, snapshot = snapshot, loadingCourses = false, manualRefresh = false, error = false, offline = false,
                    expanded = if (it.accountKey == key) it.expanded else emptySet(),
                    selection = if (it.accountKey == key) it.selection else emptySet(),
                )
            }
            persist()
        }
    }

    fun moduleRequested(courseId: String) {
        CatalogPerf.start("module")
        moduleAttemptAt[courseId] = System.currentTimeMillis()
        _state.update { it.copy(loadingModule = courseId, webCourse = courseId, error = false) }
    }

    fun recordingsLoaded(institutionId: String, courseId: String, recordings: List<BlackboardRecording>) {
        CatalogPerf.end("module", "module read (${recordings.size} recordings)")
        if (_state.value.institution?.id != institutionId) return
        val before = _state.value.snapshot.newIds
        _state.update {
            it.copy(
                snapshot = NewRecordings.applyScan(it.snapshot, courseId, recordings, System.currentTimeMillis()),
                loadingModule = null, webCourse = courseId, error = false, offline = false,
                manualRefresh = it.manualRefresh && it.scanQueue.isNotEmpty(),
            )
        }
        persist()
        // Recordings that appeared since the module was last read: recorded in the Notification
        // Center (the student is looking at Courses, so no Android alert). Same key as the
        // background check, so a recording is never notified twice.
        val appeared = recordings.filter { it.id in _state.value.snapshot.newIds && it.id !in before }
        val account = _state.value.accountKey
        if (appeared.isNotEmpty() && AccountKey.isKnown(account)) {
            viewModelScope.launch {
                appeared.forEach { r -> com.lectra.app.notifications.NewRecordingNotices.post(getApplication(), institutionId, account, r, show = false) }
            }
        }
    }

    fun error() {
        CatalogPerf.end("courses", "read failed")
        // The saved catalog is kept as it is; only the banner changes. A recording
        // waiting for its module is not opened later, by surprise.
        _state.update { it.copy(loadingCourses = false, loadingModule = null, scanQueue = emptyList(), error = true, manualRefresh = false, pendingOpen = null) }
    }

    /**
     * Opens or closes a module. Returns true when it was opened and its saved
     * recordings are old enough to be read again in the background
     * ([CatalogSync.module]); the saved recordings stay visible meanwhile.
     */
    fun toggleExpanded(courseId: String, online: Boolean = true): Boolean {
        val s = _state.value
        val open = courseId !in s.expanded
        _state.update { it.copy(expanded = if (open) it.expanded + courseId else it.expanded - courseId, offline = !online) }
        persistExpanded()
        // The simulated module is local: it never loads a Blackboard page.
        if (!open || s.isSimulated(courseId)) return false
        val decision = CatalogSync.module(s.snapshot.scannedAt[courseId], moduleAttemptAt[courseId], System.currentTimeMillis(), online)
        CatalogPerf.event("module opened: automatic read=${decision.read} (${decision.reason})")
        return decision.read
    }

    /** Manual refresh (pull or Refresh button): the course list, then every module that is open. */
    fun refreshAll() {
        CatalogPerf.start("courses")
        coursesAttemptAt = System.currentTimeMillis()
        _state.update {
            it.copy(
                loadingCourses = true, manualRefresh = true, error = false,
                scanQueue = it.expanded.filter { id -> it.course(id) != null && !it.isSimulated(id) },
            )
        }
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

    private fun persistExpanded() {
        val s = _state.value
        val store = store ?: return
        val key = s.accountKey ?: return
        val ids = s.expanded.filterNot(s::isSimulated).toSet()
        viewModelScope.launch(Dispatchers.IO) { runCatching { store.saveExpanded(key, ids) } }
    }

    private fun persist() {
        val s = _state.value
        val store = store ?: return
        val key = s.accountKey ?: return
        viewModelScope.launch {
            persistLock.withLock {
                val accountChanged = withContext(Dispatchers.IO) {
                    if (!AccountKey.isKnown(key)) return@withContext false
                    runCatching {
                        store.save(key, s.snapshot)
                        if (this@BlackboardCatalogViewModel.store !== store || _state.value.accountKey != key || store.lastAccount() == key) {
                            false
                        } else {
                            store.setLastAccount(key)
                            true
                        }
                    }.getOrDefault(false)
                }
                if (accountChanged) com.lectra.app.liveclass.CalendarChanges.notifyChanged()
            }
        }
    }

}

/** Debug builds only: durations of Courses reads, for the Phase 7.3 before/after measurements. No URL, no name. */
internal object CatalogPerf {
    private val started = mutableMapOf<String, Long>()

    fun start(what: String) {
        if (!com.lectra.app.BuildConfig.DEBUG) return
        started[what] = android.os.SystemClock.elapsedRealtime()
        android.util.Log.i("LectraPerf", "$what: read started")
    }

    fun end(what: String, label: String) {
        if (!com.lectra.app.BuildConfig.DEBUG) return
        val t0 = started.remove(what) ?: return
        android.util.Log.i("LectraPerf", "$label in ${android.os.SystemClock.elapsedRealtime() - t0} ms")
    }

    fun event(text: String) {
        if (com.lectra.app.BuildConfig.DEBUG) android.util.Log.i("LectraPerf", text)
    }
}
