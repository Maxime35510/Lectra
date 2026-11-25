package com.lectra.app.ui.catalog

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.SystemClock
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.doOnLayout
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lectra.app.BuildConfig
import com.lectra.app.R
import com.lectra.app.model.Availability
import com.lectra.app.model.BlackboardCourse
import com.lectra.app.model.BlackboardRecording
import com.lectra.app.web.BlackboardSessionViewModel
import com.lectra.app.web.BlackboardWebPolicy
import com.lectra.app.web.OneShotPopupGate
import org.json.JSONArray
import org.json.JSONTokener

private const val RECORDINGS_SUFFIX = "/outline/collab/launchRecordings"

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BlackboardCatalogScreen(
    viewModel: BlackboardCatalogViewModel,
    sessionViewModel: BlackboardSessionViewModel,
    onBack: () -> Unit,
    onUseRecording: (BlackboardRecording) -> Unit,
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
    val closePopupWindow = remember {
        Runnable {
            popupGate.disarm()
            webView?.settings?.javaScriptCanOpenWindowsAutomatically = false
        }
    }

    val goBack: () -> Unit = {
        when {
            state.browserVisible -> {
                handler.removeCallbacks(closePopupWindow)
                closePopupWindow.run()
                viewModel.hideBrowser()
                // If the player replaced the recordings list, reload the list:
                // this stops playback and keeps "Open recording" usable.
                val course = state.selectedCourse
                if (course != null && webView?.url?.let(::isCollaborateRecordingList) != true) {
                    viewModel.loading()
                    webView?.loadUrl(recordingsPath(course.id))
                }
            }
            state.selectedCourse != null -> {
                viewModel.showCourses()
                webView?.loadUrl(BlackboardWebPolicy.BLACKBOARD_COURSES)
            }
            else -> onBack()
        }
    }
    BackHandler(onBack = goBack)

    val useRecording: (BlackboardRecording) -> Unit = { recording ->
        closePopupWindow.run()
        viewModel.hideBrowser()
        onUseRecording(recording)
    }

    DisposableEffect(Unit) {
        onDispose {
            handler.removeCallbacksAndMessages(null)
            CookieManager.getInstance().flush()
            webView?.destroy()
            webView = null
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (state.selectedCourse == null) "My Courses" else "My Recordings") },
                navigationIcon = {
                    IconButton(onClick = goBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), stringResource(R.string.back))
                    }
                },
                actions = {
                    val recording = state.selectedRecording
                    if (state.browserVisible && recording != null) {
                        TextButton(onClick = { useRecording(recording) }) { Text("Use this recording") }
                    }
                },
            )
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
                        webChromeClient = securePopupClient(
                            onAllowed = { loadUrl(it) },
                            onBlocked = viewModel::error,
                            allowProgrammatic = {
                                val allowed = popupGate.consume(SystemClock.elapsedRealtime())
                                handler.removeCallbacks(closePopupWindow)
                                settings.javaScriptCanOpenWindowsAutomatically = false
                                allowed
                            },
                        )
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(
                                view: WebView,
                                request: WebResourceRequest,
                            ): Boolean {
                                if (!request.isForMainFrame) return false
                                return !BlackboardWebPolicy.isAllowedTopLevelNavigation(
                                    request.url.toString(),
                                )
                            }

                            override fun onPageFinished(view: WebView, url: String) {
                                val uri = url.toUri()
                                // Same evidence rule as the Phase 2 browser: only an
                                // Ultra route (or Collaborate) proves the session.
                                val location = BlackboardWebPolicy.classify(url)
                                val authenticated = BlackboardWebPolicy.isAuthenticatedLearnPage(url)
                                sessionViewModel.onPageFinished(location, authenticated)
                                if (location == BlackboardWebPolicy.Location.MICROSOFT_AUTHENTICATION ||
                                    (location == BlackboardWebPolicy.Location.BLACKBOARD && !authenticated)
                                ) {
                                    // Sign-in is required: it cannot happen in this hidden
                                    // WebView, so show the "verify the session" message.
                                    viewModel.error()
                                }
                                when {
                                    uri.host == com.lectra.app.web.LectureLinks.BLACKBOARD_HOST &&
                                        uri.path == "/ultra/course" -> handler.postDelayed({
                                            view.evaluateJavascript(CLICK_ALL_COURSES, null)
                                            handler.postDelayed({ parseCourses(view, viewModel) }, 800)
                                        }, 1_000)
                                    uri.host == com.lectra.app.web.LectureLinks.BLACKBOARD_HOST &&
                                        uri.path?.endsWith(RECORDINGS_SUFFIX) == true ->
                                        handler.postDelayed({
                                            // Keep the signed LTI URL inside the WebView process.
                                            view.evaluateJavascript(OPEN_COLLABORATE_FRAME, null)
                                            // Some WebView versions do not report a second
                                            // onPageFinished when location.assign promotes
                                            // the LTI iframe. The parser also self-retries.
                                            handler.postDelayed({
                                                parseRecordings(view, viewModel)
                                            }, 3_000)
                                        }, 1_200)
                                    uri.host == BlackboardWebPolicy.COLLABORATE_LTI_HOST &&
                                        uri.path == "/collab/ui/scheduler/recording" ->
                                        handler.postDelayed({
                                            parseRecordings(view, viewModel)
                                        }, 1_200)
                                }
                                CookieManager.getInstance().flush()
                            }

                            override fun onRenderProcessGone(
                                view: WebView,
                                detail: RenderProcessGoneDetail,
                            ): Boolean {
                                view.destroy()
                                viewModel.error()
                                return true
                            }
                        }
                        doOnLayout {
                            if (it.width > 0 && it.height > 0) {
                                // Returning to this screen resumes the module
                                // the user had open instead of a stale list.
                                viewModel.loading()
                                loadUrl(
                                    viewModel.state.value.selectedCourse?.let { course -> recordingsPath(course.id) }
                                        ?: BlackboardWebPolicy.BLACKBOARD_COURSES,
                                )
                            }
                        }
                    }
                    FrameLayout(context).apply {
                        addView(configured, FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        ))
                    }
                },
            )

            if (!state.browserVisible) {
                Surface(Modifier.fillMaxSize()) {
                    CatalogContent(
                        state = state,
                        onQuery = viewModel::query,
                        onRefresh = {
                            viewModel.loading()
                            val course = state.selectedCourse
                            webView?.loadUrl(
                                if (course == null) BlackboardWebPolicy.BLACKBOARD_COURSES
                                else recordingsPath(course.id),
                            )
                        },
                        onCourse = { course ->
                            viewModel.selectCourse(course)
                            webView?.loadUrl(recordingsPath(course.id))
                        },
                        onRecording = viewModel::selectRecording,
                        onOpen = { recording ->
                            viewModel.showRecording(recording)
                            // The native button is the user gesture authorizing
                            // exactly one validated Collaborate playback popup.
                            popupGate.arm(SystemClock.elapsedRealtime())
                            webView?.settings?.javaScriptCanOpenWindowsAutomatically = true
                            handler.removeCallbacks(closePopupWindow)
                            handler.postDelayed(closePopupWindow, OneShotPopupGate.DEFAULT_VALIDITY_MILLIS)
                            webView?.evaluateJavascript(openRecordingScript(recording.id), null)
                        },
                        onUse = useRecording,
                    )
                }
            }
        }
    }
}

@Composable
private fun CatalogContent(
    state: BlackboardCatalogState,
    onQuery: (String) -> Unit,
    onRefresh: () -> Unit,
    onCourse: (BlackboardCourse) -> Unit,
    onRecording: (BlackboardRecording) -> Unit,
    onOpen: (BlackboardRecording) -> Unit,
    onUse: (BlackboardRecording) -> Unit,
) {
    val query = state.query.trim()
    val courses = state.courses.filter { query.isEmpty() || it.name.contains(query, true) }
    val recordings = state.recordings.filter {
        query.isEmpty() || it.title.contains(query, true) || it.date.contains(query, true)
    }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = state.query,
                onValueChange = onQuery,
                label = { Text("Search") },
                modifier = Modifier.weight(1f),
                singleLine = true,
            )
            OutlinedButton(onClick = onRefresh) { Text("Refresh") }
        }
        when {
            state.loading -> CircularProgressIndicator()
            state.error -> Text("Blackboard data could not be read. Open Blackboard and verify the session.", color = MaterialTheme.colorScheme.error)
            state.selectedCourse == null -> LazyColumn {
                items(courses, key = BlackboardCourse::id) { course ->
                    ListItem(
                        headlineContent = { Text(course.name) },
                        supportingContent = { Text(course.id) },
                        modifier = Modifier.clickable { onCourse(course) },
                    )
                }
            }
            else -> {
                Text(state.selectedCourse.name, style = MaterialTheme.typography.titleMedium)
                when {
                    state.recordings.isEmpty() -> Text("No recordings are currently available for this module.")
                    recordings.isEmpty() -> Text("No recordings match your search.")
                }
                LazyColumn {
                    items(recordings, key = BlackboardRecording::id) { recording ->
                        Column(Modifier.fillMaxWidth().clickable { onRecording(recording) }.padding(vertical = 8.dp)) {
                            Text(recording.title, style = MaterialTheme.typography.titleSmall)
                            Text("${recording.date} · ${recording.duration}")
                            Text("Captions: ${recording.captions.name.lowercase()} · Download: ${recording.authorizedDownload.name.lowercase()}")
                            if (state.selectedRecording?.id == recording.id) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(onClick = { onOpen(recording) }) { Text("Open recording") }
                                    OutlinedButton(onClick = { onUse(recording) }) { Text("Use this recording") }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun recordingsPath(courseId: String) =
    "https://${com.lectra.app.web.LectureLinks.BLACKBOARD_HOST}/ultra/courses/$courseId$RECORDINGS_SUFFIX"

private fun isCollaborateRecordingList(url: String): Boolean {
    val uri = url.toUri()
    return uri.scheme == "https" &&
        uri.host == BlackboardWebPolicy.COLLABORATE_LTI_HOST &&
        uri.path == "/collab/ui/scheduler/recording"
}

private fun parseCourses(view: WebView, model: BlackboardCatalogViewModel, attempt: Int = 0) {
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
                view.postDelayed({ parseCourses(view, model, attempt + 1) }, 1_000)
            } else {
                model.coursesLoaded(courses)
            }
        }.onFailure { model.error() }
    }
}

private fun parseRecordings(
    view: WebView,
    model: BlackboardCatalogViewModel,
    attempt: Int = 0,
) {
    val course = model.state.value.selectedCourse ?: return model.error()
    view.evaluateJavascript(RECORDINGS_SCRIPT) { raw ->
        runCatching {
            val array = resultArray(raw)
            List(array.length()) { index ->
                val item = array.getJSONObject(index)
                BlackboardRecording(
                    id = item.getString("id"),
                    courseId = course.id,
                    courseName = course.name,
                    title = item.getString("title"),
                    date = item.optString("date"),
                    duration = item.optString("duration"),
                    captions = if (item.optBoolean("captions")) Availability.AVAILABLE else Availability.UNAVAILABLE,
                    authorizedDownload = Availability.UNKNOWN,
                    sourcePath = "/ultra/courses/${course.id}$RECORDINGS_SUFFIX",
                )
            }
        }.onSuccess { recordings ->
            // Collaborate renders the Angular table after onPageFinished.
            // Poll the reviewed DOM briefly; an empty result is accepted only
            // after the page has had time to finish its own authorized fetch.
            if (recordings.isEmpty() && attempt < 8) {
                view.postDelayed({ parseRecordings(view, model, attempt + 1) }, 1_000)
            } else {
                model.recordingsLoaded(recordings)
            }
        }.onFailure { model.error() }
    }
}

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
            child.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    if (!request.isForMainFrame) return false
                    val target = request.url.toString()
                    if (BlackboardWebPolicy.isAllowedTopLevelNavigation(target)) onAllowed(target) else onBlocked()
                    view.destroy()
                    return true
                }
            }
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

private val OPEN_COLLABORATE_FRAME = """
    (() => { const frame = document.querySelector('iframe[name="collab-iframe"]');
      if (frame && frame.src) location.assign(frame.src); })()
""".trimIndent()

private val RECORDINGS_SCRIPT = """
    (() => JSON.stringify([...document.querySelectorAll('tr.recording-row-all-recordings')].map(row => {
      const button = row.querySelector('button[id^="recording-"][id$="-launch-dropdown-toggle"]');
      const id = (button?.id || '').replace(/^recording-/, '').replace(/-launch-dropdown-toggle$/, '');
      const text = (row.innerText || '').replace(/\s+/g, ' ').trim();
      const date = text.match(/Date:\s*(.*?)\s*Duration:/)?.[1] || '';
      const duration = text.match(/Duration:\s*([0-9:]+)/)?.[1] || '';
      return { id, title: (button?.innerText || '').trim(), date, duration, captions: !/No captions/i.test(text) };
    }).filter(x => /^[a-f0-9]{32}$/i.test(x.id))))()
""".trimIndent()

private fun openRecordingScript(id: String): String {
    require(id.matches(Regex("[a-f0-9]{32}", RegexOption.IGNORE_CASE)))
    return """
        (() => { const b = document.querySelector('#recording-$id-launch-dropdown-toggle');
          if (!b) return; b.click(); setTimeout(() => {
            const watch = [...document.querySelectorAll('button')].find(x =>
              (x.innerText || '').trim() === 'Watch now' && getComputedStyle(x).display !== 'none');
            if (watch) watch.click();
          }, 400); })()
    """.trimIndent()
}
