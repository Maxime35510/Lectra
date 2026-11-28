package com.lectra.app.ui.catalog

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.SystemClock
import android.view.MotionEvent
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import com.lectra.app.util.NetworkState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import androidx.core.view.doOnLayout
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lectra.app.BuildConfig
import com.lectra.app.R
import com.lectra.app.catalog.ModulePageRead
import com.lectra.app.catalog.PlayerOpenAttempt
import com.lectra.app.catalog.RecordingAccess
import com.lectra.app.catalog.RecordingStatus
import com.lectra.app.catalog.RecordingStatuses
import com.lectra.app.model.Availability
import com.lectra.app.model.BlackboardCourse
import com.lectra.app.model.BlackboardRecording
import com.lectra.app.ui.components.EmptyState
import com.lectra.app.ui.components.SectionHeader
import com.lectra.app.util.ModuleNames
import com.lectra.app.util.RecordingDates
import com.lectra.app.util.RelativeTime
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import com.lectra.app.ui.components.StatusChip
import com.lectra.app.ui.components.ChipTone
import com.lectra.app.web.BlackboardSessionViewModel
import com.lectra.app.web.BlackboardWebPolicy
import com.lectra.app.web.CollaborateLaunch
import com.lectra.app.web.LectureLinks
import com.lectra.app.web.OneShotPopupGate
import org.json.JSONArray
import org.json.JSONTokener

/**
 * Work in progress on the hidden page: the module being read and the recording
 * being opened. A newer navigation replaces them, so an older read never files
 * its result under another module and never continues after it was replaced.
 */
private class HiddenPageWork {
    var module: ModulePageRead? = null
    var player: PlayerOpenAttempt? = null

    /** What to do after a module was read (continue "Check all modules" or a pending open). */
    var afterModule: () -> Unit = {}
}

/**
 * Courses tab. A hidden WebView (the same hardened setup as Phase 3) reads
 * Blackboard's own pages; what it reads is cached per account on the phone.
 * Recordings are only opened in Collaborate's player: Lectra never downloads a
 * recording whose download the provider does not offer.
 */
// ClickableViewAccessibility: the WebView's touch listener only observes touches and
// returns false, so the WebView keeps its own click and accessibility handling.
@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
@Composable
fun BlackboardCatalogScreen(
    viewModel: BlackboardCatalogViewModel,
    sessionViewModel: BlackboardSessionViewModel,
    onConnect: () -> Unit,
    onUseRecording: (BlackboardRecording) -> Unit,
    onProcessSelection: (List<BlackboardRecording>) -> Unit,
    onBrowserVisibleChange: (Boolean) -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var webView by remember { mutableStateOf<WebView?>(null) }
    val handler = remember { Handler(Looper.getMainLooper()) }
    // Collaborate's "Watch now" opens the player with window.open() after an
    // asynchronous request, so the click is not a page-level user gesture.
    // The native "Open recording" tap arms a one-shot, time-limited window
    // during which exactly one popup may be created; its target is still
    // validated against the host allowlist before being loaded.
    val popupGate = remember { OneShotPopupGate() }
    val work = remember { HiddenPageWork() }
    var signInRequired by remember { mutableStateOf(Runnable {}) }
    var webReady by remember { mutableStateOf(false) }
    val context = LocalContext.current
    // Phase 7.3: the saved catalog is shown at once; Blackboard is read only when
    // the saved module list is old (CatalogSync), never on every tab switch.
    // The key's own value is used (not the state read later), so this runs once per showing.
    val ready = webReady
    LaunchedEffect(ready) {
        if (ready && viewModel.onCoursesShown(NetworkState.isOnline(context))) {
            viewModel.loadingCourses()
            work.module = null
            webView?.loadUrl(BlackboardWebPolicy.BLACKBOARD_COURSES)
        }
    }
    val listState = rememberLazyListState(state.scrollIndex, state.scrollOffset)
    DisposableEffect(Unit) {
        onDispose {
            viewModel.saveScroll(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset)
            viewModel.onScreenDisposed()
        }
    }
    val closePopupWindow = remember {
        Runnable {
            popupGate.disarm()
            webView?.settings?.javaScriptCanOpenWindowsAutomatically = false
        }
    }

    // One popup may follow, for a short time: after Lectra clicks Watch now, or after
    // the student touches the visible page. Its target is still checked against the allowlist.
    val armPopup: () -> Unit = {
        popupGate.arm(SystemClock.elapsedRealtime())
        webView?.settings?.javaScriptCanOpenWindowsAutomatically = true
        handler.removeCallbacks(closePopupWindow)
        handler.postDelayed(closePopupWindow, OneShotPopupGate.DEFAULT_VALIDITY_MILLIS)
    }
    val loadCourses: () -> Unit = {
        work.module = null
        work.player = null
        webView?.loadUrl(BlackboardWebPolicy.BLACKBOARD_COURSES)
    }
    val loadModule: (String) -> Unit = { courseId ->
        viewModel.moduleRequested(courseId)
        val read = ModulePageRead(courseId, SystemClock.elapsedRealtime())
        work.module = read
        work.player = null
        webView?.loadUrl(CollaborateLaunch.learnLaunchUrl(courseId))
        handler.postDelayed({ webView?.let { pollModuleRead(it, read, work, viewModel, handler) } }, ModulePageRead.POLL_MS)
    }
    val openNow: (BlackboardRecording) -> Unit = { recording ->
        viewModel.showRecording(recording)
        CatalogPerf.start("player")
        val attempt = PlayerOpenAttempt(recording.id, SystemClock.elapsedRealtime())
        work.player = attempt
        handler.post {
            webView?.let { view ->
                pollPlayerOpen(view, attempt, work, handler, armPopup, closePopupWindow) {
                    CatalogPerf.event("player: gave up after ${attempt.clicks} click(s)")
                    Toast.makeText(context, "Collaborate did not open the player. Tap Watch now in the list.", Toast.LENGTH_LONG).show()
                }
            }
        }
    }
    // Continues "Check all modules" or a pending "Open recording" once a page was read.
    val continueWork: () -> Unit = {
        val pending = viewModel.state.value.pendingOpen
        val s = viewModel.state.value
        when {
            pending != null && s.recording(pending)?.courseId == s.webCourse ->
                viewModel.consumePendingOpen()?.let { id -> s.recording(id)?.let(openNow) }
            else -> viewModel.takeNextScan()?.let(loadModule)
        }
    }
    work.afterModule = continueWork

    val closeBrowser: () -> Unit = {
        handler.removeCallbacks(closePopupWindow)
        closePopupWindow.run()
        work.player = null
        viewModel.hideBrowser()
        // If the player replaced the recordings list, reload the list: this
        // stops playback and keeps "Open recording" usable.
        val course = viewModel.state.value.webCourse
        if (course != null && !CollaborateLaunch.isRecordingList(webView?.url)) loadModule(course)
    }
    BackHandler(enabled = state.browserVisible || state.selection.isNotEmpty()) {
        if (state.browserVisible) closeBrowser() else viewModel.clearSelection()
    }
    DisposableEffect(state.browserVisible) {
        onBrowserVisibleChange(state.browserVisible)
        onDispose { }
    }

    val useRecording: (BlackboardRecording) -> Unit = { recording ->
        closePopupWindow.run()
        viewModel.hideBrowser()
        viewModel.markSeen(listOf(recording.id))
        onUseRecording(recording)
    }

    DisposableEffect(Unit) {
        onDispose {
            handler.removeCallbacksAndMessages(null)
            CookieManager.getInstance().flush()
            webView?.destroy()
            webView = null
            viewModel.hideBrowser()
            onBrowserVisibleChange(false)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (state.browserVisible) state.openedRecording?.title ?: "Recording" else "Courses", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    if (state.browserVisible) {
                        IconButton(onClick = closeBrowser) {
                            Icon(painterResource(R.drawable.ic_arrow_back), stringResource(R.string.back))
                        }
                    }
                },
                actions = {
                    val recording = state.openedRecording
                    if (state.browserVisible && recording != null) {
                        TextButton(onClick = { useRecording(recording) }) { Text("Use on Home") }
                    } else if (!state.browserVisible) {
                        IconButton(
                            enabled = !state.busy,
                            onClick = {
                                // Course list first, then the modules that are open.
                                viewModel.setOffline(!NetworkState.isOnline(context))
                                viewModel.refreshAll()
                                loadCourses()
                            },
                        ) { Icon(painterResource(R.drawable.ic_refresh), "Refresh") }
                    }
                },
            )
        },
        bottomBar = {
            if (!state.browserVisible && state.selection.isNotEmpty()) SelectionBar(state, viewModel::clearSelection, onProcessSelection)
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            AndroidView(
                modifier = Modifier.fillMaxSize().alpha(if (state.browserVisible) 1f else 0.01f),
                factory = { context ->
                    WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)
                    val configured = WebView(context).apply {
                        val currentWebView = this
                        webView = this
                        settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            allowFileAccess = false
                            allowContentAccess = false
                            allowFileAccessFromFileURLs = false
                            allowUniversalAccessFromFileURLs = false
                            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            javaScriptCanOpenWindowsAutomatically = false
                            setSupportMultipleWindows(true)
                            safeBrowsingEnabled = true
                        }
                        CookieManager.getInstance().apply {
                            setAcceptCookie(true)
                            setAcceptThirdPartyCookies(currentWebView, true)
                        }
                        // Observes touches only (never consumes them): a touch on the visible
                        // page is the student's own action, so Collaborate's asynchronous
                        // Watch now may open one window, as in a desktop browser.
                        setOnTouchListener { _, event ->
                            if (event.action == MotionEvent.ACTION_UP && viewModel.state.value.browserVisible) armPopup()
                            false
                        }
                        webChromeClient = securePopupClient(
                            onAllowed = { target ->
                                work.player?.let { attempt ->
                                    attempt.onOpened()
                                    CatalogPerf.end("player", "player opened")
                                }
                                loadUrl(target)
                            },
                            onBlocked = viewModel::error,
                            allowProgrammatic = {
                                val allowed = popupGate.consume(SystemClock.elapsedRealtime())
                                handler.removeCallbacks(closePopupWindow)
                                settings.javaScriptCanOpenWindowsAutomatically = false
                                allowed
                            },
                        )
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                if (!request.isForMainFrame) return false
                                return !BlackboardWebPolicy.isAllowedTopLevelNavigation(request.url.toString())
                            }

                            override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                                work.module?.onLaunchSeen(CollaborateLaunch.launchCourse(url))
                            }

                            override fun onPageFinished(view: WebView, url: String) {
                                val uri = url.toUri()
                                // Same evidence rule as the Phase 2 browser: only an
                                // Ultra route (or Collaborate) proves the session.
                                val location = BlackboardWebPolicy.classify(url)
                                val authenticated = BlackboardWebPolicy.isAuthenticatedLearnPage(url)
                                handler.removeCallbacks(signInRequired)
                                if (authenticated || location == BlackboardWebPolicy.Location.COLLABORATE) {
                                    sessionViewModel.onPageFinished(location, authenticated)
                                } else if (location == BlackboardWebPolicy.Location.MICROSOFT_AUTHENTICATION ||
                                    location == BlackboardWebPolicy.Location.BLACKBOARD
                                ) {
                                    // Often only a step of a silent single sign-on chain. If
                                    // nothing follows, sign-in is required: it cannot happen in
                                    // this hidden WebView, so the screen offers "Connect Blackboard".
                                    signInRequired = Runnable {
                                        sessionViewModel.onPageFinished(location, false)
                                        viewModel.error()
                                    }
                                    handler.postDelayed(signInRequired, 8_000)
                                }
                                when {
                                    uri.host == LectureLinks.BLACKBOARD_HOST && uri.path == "/ultra/course" -> handler.postDelayed({
                                        view.evaluateJavascript(CLICK_ALL_COURSES, null)
                                        handler.postDelayed({ parseCourses(view, viewModel, continueWork) }, 800)
                                    }, 1_000)
                                    // Module pages (Learn launch, then the Collaborate list) are
                                    // followed by pollModuleRead, not by these callbacks: onward
                                    // hops do not always report onPageFinished.
                                    CollaborateLaunch.kind(url) == CollaborateLaunch.PageKind.LEARN_LAUNCH ->
                                        work.module?.onLaunchSeen(CollaborateLaunch.launchCourse(url))
                                }
                                CookieManager.getInstance().flush()
                            }

                            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                                view.destroy()
                                viewModel.error()
                                return true
                            }
                        }
                        doOnLayout {
                            // Ultra needs a laid-out page; whether to read at all is decided below.
                            if (it.width > 0 && it.height > 0) webReady = true
                        }
                    }
                    FrameLayout(context).apply {
                        addView(configured, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                    }
                },
            )

            if (!state.browserVisible) {
                Surface(Modifier.fillMaxSize()) {
                    CatalogContent(
                        state = state,
                        listState = listState,
                        onQuery = viewModel::query,
                        onConnect = onConnect,
                        onRefresh = {
                            viewModel.setOffline(!NetworkState.isOnline(context))
                            viewModel.refreshAll()
                            loadCourses()
                        },
                        onScanAll = {
                            viewModel.scanAll()
                            if (!viewModel.state.value.busy) viewModel.takeNextScan()?.let(loadModule)
                        },
                        onToggleModule = { course ->
                            if (viewModel.toggleExpanded(course.id, NetworkState.isOnline(context))) {
                                if (viewModel.state.value.busy) viewModel.enqueueScan(course.id) else loadModule(course.id)
                            }
                        },
                        onToggleSelection = viewModel::toggleSelection,
                        onOpen = { recording ->
                            val s = viewModel.state.value
                            if (s.webCourse == recording.courseId && !s.busy && CollaborateLaunch.isRecordingList(webView?.url)) {
                                openNow(recording)
                            } else {
                                viewModel.requestOpen(recording)
                                loadModule(recording.courseId)
                            }
                        },
                        onUse = useRecording,
                    )
                }
            }
        }
    }
}

@Composable
private fun SelectionBar(state: BlackboardCatalogState, onClear: () -> Unit, onProcess: (List<BlackboardRecording>) -> Unit) {
    val selected = state.selection.mapNotNull(state::recording)
    val queueable = selected.count { RecordingStatuses.canQueue(it, state.jobs, state.accountKey) }
    Surface(tonalElevation = 3.dp, shadowElevation = 6.dp) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${selected.size} selected", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                TextButton(onClick = onClear) { Text("Clear") }
                Button(onClick = { onProcess(selected); onClear() }, enabled = queueable == selected.size && selected.isNotEmpty()) {
                    Text("Process selected")
                }
            }
            val notAllowed = selected.count { it.authorizedDownload == Availability.UNAVAILABLE }
            val allowed = selected.count { it.authorizedDownload == Availability.AVAILABLE }
            Text(
                when {
                    queueable < selected.size && allowed == selected.size ->
                        "Some of these recordings are already in Downloads. Remove them from the selection to continue."
                    notAllowed == selected.size ->
                        "Collaborate's download option is off for ${if (selected.size == 1) "this recording" else "these recordings"}, " +
                            "so Lectra cannot add ${if (selected.size == 1) "it" else "them"} to the queue yet. You can still open them in the player."
                    queueable < selected.size ->
                        "Collaborate's download option is off or unknown for ${if (queueable == 0) "these recordings" else "some of these recordings"}, " +
                            "so Lectra cannot add them to the queue yet. You can still open them in the player."
                    else -> "Choose outputs and a destination for the selected recordings."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CatalogContent(
    state: BlackboardCatalogState,
    listState: LazyListState,
    onQuery: (String) -> Unit,
    onConnect: () -> Unit,
    onRefresh: () -> Unit,
    onScanAll: () -> Unit,
    onToggleModule: (BlackboardCourse) -> Unit,
    onToggleSelection: (String) -> Unit,
    onOpen: (BlackboardRecording) -> Unit,
    onUse: (BlackboardRecording) -> Unit,
) {
    val query = state.query.trim()
    val modules = state.courses.mapNotNull { course ->
        val recordings = state.recordingsOf(course.id)
        val matching = recordings.filter { query.isEmpty() || it.title.contains(query, true) || it.date.contains(query, true) }
        when {
            query.isEmpty() || course.name.contains(query, true) -> course to recordings
            matching.isNotEmpty() -> course to matching
            else -> null
        }
    }
    var details by remember { mutableStateOf<String?>(null) }
    val now = System.currentTimeMillis()
    val newRecordings = if (query.isEmpty()) {
        state.snapshot.recordings.values.flatten().filter { it.id in state.snapshot.newIds }.distinctBy { it.id }
    } else {
        emptyList()
    }
    // The pull indicator is for a refresh the student asked for; background reads
    // only show the thin bar under the header, the list stays usable.
    PullToRefreshBox(isRefreshing = state.manualRefresh && state.busy, onRefresh = onRefresh, modifier = Modifier.fillMaxSize()) {
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            OutlinedTextField(
                value = state.query,
                onValueChange = onQuery,
                placeholder = { Text("Search modules and recordings") },
                leadingIcon = { Icon(painterResource(R.drawable.ic_search), null) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val newTotal = state.snapshot.newIds.size
                Text(
                    buildString {
                        if (state.offline) append("Offline · ")
                        append(state.snapshot.lastRefreshedAt?.let { "Updated ${RelativeTime.format(it, now).replaceFirstChar(Char::lowercase)}" } ?: "Not updated yet")
                        if (newTotal > 0) append(" · $newTotal new")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onScanAll, enabled = !state.busy && state.courses.isNotEmpty()) { Text("Check all modules") }
            }
            if (state.busy) {
                val reading = state.course(state.loadingModule)?.name?.let(ModuleNames::short)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(
                        if (reading != null) "Reading $reading…" else "Reading your courses…",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        if (state.error) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(if (state.offline) "You are offline" else "Blackboard could not be read", style = MaterialTheme.typography.titleSmall)
                        Text(
                            if (state.offline) "The courses below come from the last update. Refresh when you are back online."
                            else "Your session may have expired. Sign in again; the courses shown below come from the last update.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        if (!state.offline) Button(onClick = onConnect) { Text("Connect Blackboard") }
                    }
                }
            }
        }
        if (modules.isEmpty() && !state.busy) {
            item {
                EmptyState(
                    title = if (query.isEmpty()) "No courses yet" else "Nothing matches \"$query\"",
                    body = if (query.isEmpty()) "Pull down to refresh once you are signed in to Blackboard." else "Try another word.",
                )
            }
        }
        if (newRecordings.isNotEmpty()) {
            item(key = "new") {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    SectionHeader("New recordings (${newRecordings.size})")
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                        newRecordings.forEachIndexed { i, recording ->
                            if (i > 0) HorizontalDivider(Modifier.padding(start = 52.dp))
                            RecordingRow(
                                recording = recording,
                                isNew = true,
                                status = RecordingStatuses.of(recording, state.jobs, state.accountKey),
                                selected = recording.id in state.selection,
                                showDetails = details == "new-" + recording.id,
                                module = ModuleNames.short(recording.courseName),
                                now = now,
                                onClick = { details = if (details == "new-" + recording.id) null else "new-" + recording.id },
                                onToggleSelection = { onToggleSelection(recording.id) },
                                onOpen = { onOpen(recording) },
                                onUse = { onUse(recording) },
                            )
                        }
                    }
                    SectionHeader("Modules", Modifier.padding(top = 4.dp))
                }
            }
        }
        items(modules, key = { it.first.id }) { (course, recordings) ->
            val expanded = course.id in state.expanded || (query.isNotEmpty() && recordings.isNotEmpty() && !course.name.contains(query, true))
            ModuleCard(
                state = state,
                course = course,
                recordings = recordings,
                expanded = expanded,
                details = details,
                onToggle = { onToggleModule(course) },
                onRecording = { details = if (details == it.id) null else it.id },
                onToggleSelection = onToggleSelection,
                onOpen = onOpen,
                onUse = onUse,
            )
        }
        item { Spacer(Modifier.size(16.dp)) }
    }
    }
}

@Composable
private fun ModuleCard(
    state: BlackboardCatalogState,
    course: BlackboardCourse,
    recordings: List<BlackboardRecording>,
    expanded: Boolean,
    details: String?,
    onToggle: () -> Unit,
    onRecording: (BlackboardRecording) -> Unit,
    onToggleSelection: (String) -> Unit,
    onOpen: (BlackboardRecording) -> Unit,
    onUse: (BlackboardRecording) -> Unit,
) {
    val count = state.recordingCount(course.id)
    val newCount = state.snapshot.newCount(course.id)
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(ModuleNames.short(course.name), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                // The full name stays available: shown when the module is open.
                if (expanded && ModuleNames.short(course.name) != course.name) {
                    Text(course.name, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        when (count) {
                            null -> "Not opened yet"
                            1 -> "1 recording"
                            else -> "$count recordings"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (newCount > 0) StatusChip("$newCount NEW", ChipTone.ACCENT)
                }
            }
            if (state.loadingModule == course.id) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
            }
            Icon(painterResource(if (expanded) R.drawable.ic_expand_less else R.drawable.ic_expand_more), if (expanded) "Collapse" else "Expand")
        }
        AnimatedVisibility(visible = expanded) {
            Column {
                HorizontalDivider()
                when {
                    count == null && state.loadingModule == course.id -> Text("Reading recordings…", Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall)
                    count == null -> Text("Recordings appear once the module has been read.", Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall)
                    recordings.isEmpty() -> Text("No recordings in this module.", Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall)
                }
                recordings.forEach { recording ->
                    RecordingRow(
                        recording = recording,
                        isNew = recording.id in state.snapshot.newIds,
                        status = RecordingStatuses.of(recording, state.jobs, state.accountKey),
                        selected = recording.id in state.selection,
                        showDetails = details == recording.id,
                        module = null,
                        now = System.currentTimeMillis(),
                        onClick = { onRecording(recording) },
                        onToggleSelection = { onToggleSelection(recording.id) },
                        onOpen = { onOpen(recording) },
                        onUse = { onUse(recording) },
                    )
                }
            }
        }
    }
}

@Composable
private fun RecordingRow(
    recording: BlackboardRecording,
    isNew: Boolean,
    status: RecordingStatus,
    selected: Boolean,
    showDetails: Boolean,
    module: String?,
    now: Long,
    onClick: () -> Unit,
    onToggleSelection: () -> Unit,
    onOpen: () -> Unit,
    onUse: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 4.dp, end = 16.dp, top = 6.dp, bottom = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = selected, onCheckedChange = { onToggleSelection() })
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(recording.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val date = RecordingDates.parse(recording.date)?.let { RelativeTime.format(it, now) } ?: recording.date
                Text(
                    listOfNotNull(module, date, recording.duration).filter { it.isNotBlank() }.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (isNew) StatusChip("NEW", ChipTone.ACCENT)
                    StatusChip(
                        status.label,
                        when (status) {
                            RecordingStatus.COMPLETED -> ChipTone.SUCCESS
                            RecordingStatus.FAILED -> ChipTone.ERROR
                            RecordingStatus.QUEUED, RecordingStatus.PROCESSING, RecordingStatus.DOWNLOAD_ALLOWED -> ChipTone.INFO
                            else -> ChipTone.NEUTRAL
                        },
                    )
                    if (recording.captions == Availability.AVAILABLE) StatusChip("Captions", ChipTone.NEUTRAL)
                }
            }
        }
        AnimatedVisibility(visible = showDetails) {
            Row(Modifier.padding(start = 48.dp, top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onOpen) { Text("Open in player") }
                OutlinedButton(onClick = onUse) { Text("Use on Home") }
            }
        }
    }
}


private fun parseCourses(view: WebView, model: BlackboardCatalogViewModel, then: () -> Unit, attempt: Int = 0) {
    // The page may have redirected to the sign-in page since this read was scheduled.
    if (view.url?.toUri()?.let { it.host == LectureLinks.BLACKBOARD_HOST && it.path == "/ultra/course" } != true) return
    view.evaluateJavascript(COURSES_SCRIPT) { raw ->
        runCatching {
            val array = resultArray(raw)
            List(array.length()) { index ->
                array.getJSONObject(index).let { BlackboardCourse(it.getString("id"), it.getString("name")) }
            }.filter { it.id.matches(Regex("_[0-9]+_1")) && it.name.isNotBlank() }
        }.onSuccess { courses ->
            // Blackboard Ultra renders course cards after onPageFinished, and
            // more slowly on a cold WebView. Retry briefly before accepting an
            // empty list (observed on the first load after app start).
            if (courses.isEmpty() && attempt < 10) {
                view.evaluateJavascript(CLICK_ALL_COURSES, null)
                view.postDelayed({ parseCourses(view, model, then, attempt + 1) }, 1_000)
            } else if (courses.isEmpty()) {
                // Never replace the saved catalog with an empty list read from a page that did not render.
                model.error()
            } else {
                // The signed-in user's ID only separates accounts: it is hashed, never stored.
                view.evaluateJavascript(ACCOUNT_SCRIPT) { identity ->
                    model.coursesLoaded(courses, runCatching { JSONTokener(identity).nextValue() as? String }.getOrNull())
                    then()
                }
            }
        }.onFailure { model.error() }
    }
}

/**
 * Follows one module read about once a second (see [ModulePageRead]): promotes
 * Learn's Collaborate iframe, then reads the list once it belongs to this read.
 */
private fun pollModuleRead(view: WebView, read: ModulePageRead, work: HiddenPageWork, model: BlackboardCatalogViewModel, handler: Handler) {
    if (work.module !== read || read.finished) return
    val url = view.url
    when (read.onPage(CollaborateLaunch.kind(url), CollaborateLaunch.launchCourse(url), SystemClock.elapsedRealtime())) {
        ModulePageRead.Next.WAIT -> Unit
        ModulePageRead.Next.PROMOTE_FRAME -> view.evaluateJavascript(CollaborateLaunch.PROMOTE_FRAME_SCRIPT, null)
        ModulePageRead.Next.READ_LIST -> {
            readRecordings(view, read, work, model, handler)
            return
        }
        ModulePageRead.Next.GIVE_UP -> {
            work.module = null
            CatalogPerf.event("module read gave up: the recordings list did not appear")
            model.error()
            return
        }
    }
    handler.postDelayed({ pollModuleRead(view, read, work, model, handler) }, ModulePageRead.POLL_MS)
}

private fun readRecordings(view: WebView, read: ModulePageRead, work: HiddenPageWork, model: BlackboardCatalogViewModel, handler: Handler) {
    val courseId = read.courseId
    val courseName = model.state.value.course(courseId)?.name.orEmpty()
    view.evaluateJavascript(RECORDINGS_SCRIPT) { raw ->
        if (work.module !== read) return@evaluateJavascript
        runCatching {
            val array = resultArray(raw)
            List(array.length()) { index ->
                val item = array.getJSONObject(index)
                BlackboardRecording(
                    id = item.getString("id"),
                    courseId = courseId,
                    courseName = courseName,
                    title = item.getString("title"),
                    date = item.optString("date"),
                    duration = item.optString("duration"),
                    captions = RecordingAccess.captions(item.optFlag("subtitles"), item.optBoolean("noCaptionsText")),
                    authorizedDownload = RecordingAccess.download(item.optFlag("canDownload")),
                    sourcePath = "/ultra/courses/$courseId${CollaborateLaunch.LEARN_SUFFIX}",
                )
            }
        }.onSuccess { recordings ->
            // Collaborate renders its table after its own fetch: an empty list is
            // accepted only after several reads (ModulePageRead.MAX_EMPTY_READS).
            if (read.onListRead(recordings.size)) {
                work.module = null
                model.recordingsLoaded(courseId, recordings)
                work.afterModule()
            } else {
                handler.postDelayed({ pollModuleRead(view, read, work, model, handler) }, ModulePageRead.POLL_MS)
            }
        }.onFailure {
            work.module = null
            model.error()
        }
    }
}

/**
 * Follows one "Open in player" (see [PlayerOpenAttempt]): asks the list whether
 * Watch now has its playback link; when it has, arms the one-shot popup gate
 * and clicks it. Only the presence of the link is checked, never its value.
 */
private fun pollPlayerOpen(
    view: WebView,
    attempt: PlayerOpenAttempt,
    work: HiddenPageWork,
    handler: Handler,
    armPopup: () -> Unit,
    closePopup: Runnable,
    onGiveUp: () -> Unit,
) {
    if (work.player !== attempt) return
    when (attempt.tick(SystemClock.elapsedRealtime())) {
        PlayerOpenAttempt.Next.STOP -> return
        PlayerOpenAttempt.Next.GIVE_UP -> {
            work.player = null
            closePopup.run()
            onGiveUp()
            return
        }
        PlayerOpenAttempt.Next.WAIT -> Unit
        PlayerOpenAttempt.Next.CHECK -> if (CollaborateLaunch.isRecordingList(view.url)) {
            view.evaluateJavascript(watchNowScript(attempt.recordingId, click = false)) { state ->
                if (work.player !== attempt || state?.trim('"') != "ready") return@evaluateJavascript
                armPopup()
                view.evaluateJavascript(watchNowScript(attempt.recordingId, click = true)) { clicked ->
                    if (clicked?.trim('"') == "clicked") {
                        attempt.onClicked(SystemClock.elapsedRealtime())
                        CatalogPerf.event("player: Watch now clicked (${attempt.clicks})")
                    } else {
                        closePopup.run()
                    }
                }
            }
        }
    }
    handler.postDelayed({ pollPlayerOpen(view, attempt, work, handler, armPopup, closePopup, onGiveUp) }, PlayerOpenAttempt.POLL_MS)
}

/** A JSON boolean, or null when the page could not provide it. */
private fun org.json.JSONObject.optFlag(name: String): Boolean? = if (opt(name) is Boolean) getBoolean(name) else null

private fun resultArray(raw: String): JSONArray {
    val decoded = JSONTokener(raw).nextValue() as String
    return JSONArray(decoded)
}

private fun securePopupClient(
    onAllowed: (String) -> Unit,
    onBlocked: () -> Unit,
    allowProgrammatic: () -> Boolean,
) =
    object : WebChromeClient() {
        override fun onCreateWindow(view: WebView?, dialog: Boolean, gesture: Boolean, message: Message?): Boolean {
            val context = view?.context ?: return false
            val transport = message?.obj as? WebView.WebViewTransport ?: return false
            if (!gesture && !allowProgrammatic()) return false
            val child = WebView(context)
            var navigated = false
            child.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    if (!request.isForMainFrame) return false
                    navigated = true
                    val target = request.url.toString()
                    if (BlackboardWebPolicy.isAllowedTopLevelNavigation(target)) onAllowed(target) else onBlocked()
                    view.destroy()
                    return true
                }
            }
            // A window that never navigates (an empty window.open) is destroyed
            // instead of staying alive in the background.
            view.postDelayed({ if (!navigated) child.destroy() }, OneShotPopupGate.DEFAULT_VALIDITY_MILLIS)
            transport.webView = child
            message.sendToTarget()
            return true
        }
    }

private val CLICK_ALL_COURSES = """
    (() => { const e = [...document.querySelectorAll('a,button')]
      .find(x => (x.innerText || '').trim().toLowerCase().includes('view all courses')); if (e) e.click(); })()
""".trimIndent()

private val COURSES_SCRIPT = """
    (() => JSON.stringify([...document.querySelectorAll('article[data-course-id]')].map(card => ({
      id: card.getAttribute('data-course-id') || '',
      name: (card.querySelector('a.course-title')?.innerText || '').replace(/\s+/g, ' ').trim()
    }))))()
""".trimIndent()

/**
 * Blackboard's internal user ID (for example "_12345_1") from the page's own
 * initial context, used only to keep accounts apart: it is hashed at once and
 * never stored. No other field is read. (The side menu that shows the user's
 * name is not rendered at phone width, measured on the owner's phone.)
 */
private val ACCOUNT_SCRIPT = """
    (() => { const id = window.__initialContext && window.__initialContext.user && window.__initialContext.user.id;
      return (typeof id === 'string' && /^_[0-9]+_[0-9]+${'$'}/.test(id)) ? id : ''; })()
""".trimIndent()

/**
 * Reads the recordings table Collaborate rendered. Besides the visible text,
 * it reads three booleans from the row's own data, which Collaborate already
 * sent to the student's page: `canDownload` (the instructor's "Allow recording
 * downloads" setting) and whether uploaded, embedded or automatic subtitles
 * exist. No link, token or other field is read. A flag that is missing stays
 * null, so Lectra shows the download as unknown rather than guessing.
 */
private val RECORDINGS_SCRIPT = """
    (() => JSON.stringify([...document.querySelectorAll('tr.recording-row-all-recordings')].map(row => {
      const button = row.querySelector('button[id^="recording-"][id${'$'}="-launch-dropdown-toggle"]');
      const id = (button?.id || '').replace(/^recording-/, '').replace(/-launch-dropdown-toggle${'$'}/, '');
      const text = (row.innerText || '').replace(/\s+/g, ' ').trim();
      const date = text.match(/Date:\s*(.*?)\s*Duration:/)?.[1] || '';
      const duration = text.match(/Duration:\s*([0-9:]+)/)?.[1] || '';
      let canDownload = null, subtitles = null;
      try {
        const scope = window.angular && angular.element(row).scope();
        const rec = scope && (scope.recording || scope.row);
        if (rec && rec.id === id) {
          if (typeof rec.canDownload === 'boolean') canDownload = rec.canDownload;
          subtitles = !!(rec.userSubtitles || rec.embeddedSubtitles || rec.asrSubtitles);
        }
      } catch (e) { }
      return { id, title: (button?.innerText || '').trim(), date, duration, noCaptionsText: /No captions/i.test(text), canDownload, subtitles };
    }).filter(x => /^[a-f0-9]{32}${'$'}/i.test(x.id))))()
""".trimIndent()

/**
 * Collaborate's own "Watch now" for one recording. Opens the recording's menu
 * (again after 3 s if it closed), then reports whether Watch now is ready:
 * Collaborate fetches the playback link when the menu opens (measured 100 to
 * 400 ms, class `loading-button--not-allowed` meanwhile); clicking earlier
 * opens an empty window. With [click], clicks it once ready. Only the presence
 * of the link is checked, never its value. Returns 'missing', 'opening',
 * 'loading', 'ready' or 'clicked'.
 */
private fun watchNowScript(id: String, click: Boolean): String {
    require(id.matches(Regex("[a-f0-9]{32}", RegexOption.IGNORE_CASE)))
    return """
        (() => { const toggle = document.querySelector('#recording-$id-launch-dropdown-toggle');
          if (!toggle) return 'missing';
          const row = toggle.closest('tr') || document;
          const holder = row.querySelector('.launch-button') || document.querySelector('.launch-button');
          const button = holder && holder.querySelector('button');
          const shown = !!(button && button.getClientRects().length > 0 && getComputedStyle(holder).display !== 'none');
          if (!shown || window.__lectraMenu !== '$id') {
            const now = Date.now();
            if (window.__lectraMenu !== '$id' || now - (window.__lectraMenuAt || 0) > 3000) {
              toggle.click(); window.__lectraMenu = '$id'; window.__lectraMenuAt = now;
            }
            return 'opening';
          }
          if ((button.className || '').includes('not-allowed') || button.disabled) return 'loading';
          try {
            const ctrl = window.angular && angular.element(holder).scope()?.launchRecordingButton;
            if (ctrl && typeof ctrl.launchLink === 'string' && (ctrl.launchLink.length === 0 || ctrl.loading)) return 'loading';
          } catch (e) { }
          if (!$click) return 'ready';
          button.click();
          return 'clicked'; })()
    """.trimIndent()
}
