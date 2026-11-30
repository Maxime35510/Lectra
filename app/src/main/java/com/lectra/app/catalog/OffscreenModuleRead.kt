package com.lectra.app.catalog

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import com.lectra.app.institution.Institution
import com.lectra.app.model.BlackboardRecording
import com.lectra.app.web.BlackboardWebPolicy
import com.lectra.app.web.CollaborateLaunch
import com.lectra.app.web.WebSessions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/**
 * One read of a module's recordings list without a screen, for the
 * background check for new recordings: the same pages Courses reads (Learn's
 * Collaborate page, then Collaborate's list), in the institution's own
 * WebView profile and with its navigation allowlist, the same script and
 * the same rules ([ModulePageRead]). Reads recording IDs and titles only;
 * never a link, token or cookie. An expired session ends the read.
 */
object OffscreenModuleRead {
    sealed interface Result {
        data class Recordings(val recordings: List<BlackboardRecording>) : Result
        data object SignedOut : Result
        data object NoAnswer : Result
    }

    private const val TIMEOUT_MS = 60_000L

    suspend fun read(context: Context, institution: Institution, courseId: String, courseName: String): Result {
        require(courseId.matches(Regex("_[0-9]+_1")))
        return withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { continuation ->
                val session = ReadSession(context.applicationContext, institution, courseId, courseName) { result ->
                    if (continuation.isActive) continuation.resume(result)
                }
                continuation.invokeOnCancellation { Handler(Looper.getMainLooper()).post { session.close() } }
                session.start()
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private class ReadSession(
        private val context: Context,
        private val institution: Institution,
        private val courseId: String,
        private val courseName: String,
        private val onResult: (Result) -> Unit,
    ) {
        private val handler = Handler(Looper.getMainLooper())
        private val policy = BlackboardWebPolicy(institution)
        private var view: WebView? = null
        private var done = false
        private var lastLocation = BlackboardWebPolicy.Location.BLACKBOARD
        private var lastLearnAuthenticated = false
        private val read = ModulePageRead(courseId, SystemClock.elapsedRealtime(), timeoutMs = TIMEOUT_MS - 5_000)

        fun start() {
            val web = WebSessions.create(context, institution)
            view = web
            // Off-screen: a desktop-sized layout so Collaborate renders its table (as for the download offer).
            web.measure(View.MeasureSpec.makeMeasureSpec(1280, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(900, View.MeasureSpec.EXACTLY))
            web.layout(0, 0, 1280, 900)
            web.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                    request.isForMainFrame && !policy.isAllowedTopLevelNavigation(request.url.toString())

                override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                    handler.post { finish(Result.NoAnswer) }
                    return true
                }

                override fun onPageFinished(view: WebView, url: String) {
                    if (done) return
                    lastLocation = policy.classify(url)
                    lastLearnAuthenticated = policy.isAuthenticatedLearnPage(url)
                    read.onLaunchSeen(CollaborateLaunch.launchCourse(url, policy))
                }
            }
            handler.postDelayed({ finish(if (signedOut()) Result.SignedOut else Result.NoAnswer) }, TIMEOUT_MS)
            web.loadUrl(CollaborateLaunch.learnLaunchUrl(policy, courseId))
            handler.postDelayed(::poll, ModulePageRead.POLL_MS)
        }

        private fun poll() {
            val web = view ?: return
            if (done) return
            // A sign-in page instead of Blackboard: the session expired. Nothing is retried in a loop.
            if (signedOut() && lastLocation == BlackboardWebPolicy.Location.SIGN_IN) return finish(Result.SignedOut)
            val url = web.url
            when (read.onPage(CollaborateLaunch.kind(url, policy), CollaborateLaunch.launchCourse(url, policy), SystemClock.elapsedRealtime())) {
                ModulePageRead.Next.WAIT -> Unit
                ModulePageRead.Next.PROMOTE_FRAME -> web.evaluateJavascript(CollaborateLaunch.PROMOTE_FRAME_SCRIPT, null)
                ModulePageRead.Next.READ_LIST -> {
                    web.evaluateJavascript(RecordingsList.SCRIPT) { raw ->
                        if (done) return@evaluateJavascript
                        val recordings = runCatching { RecordingsList.parse(raw, courseId, courseName) }.getOrNull()
                        when {
                            recordings == null -> finish(Result.NoAnswer)
                            read.onListRead(recordings.size) -> finish(Result.Recordings(recordings))
                            else -> handler.postDelayed(::poll, ModulePageRead.POLL_MS)
                        }
                    }
                    return
                }
                ModulePageRead.Next.GIVE_UP -> return finish(if (signedOut()) Result.SignedOut else Result.NoAnswer)
            }
            handler.postDelayed(::poll, ModulePageRead.POLL_MS)
        }

        private fun signedOut(): Boolean =
            lastLocation == BlackboardWebPolicy.Location.SIGN_IN ||
                (lastLocation == BlackboardWebPolicy.Location.BLACKBOARD && !lastLearnAuthenticated && view?.url?.let(policy::isAuthenticatedLearnPage) == false &&
                    CollaborateLaunch.kind(view?.url, policy) == CollaborateLaunch.PageKind.OTHER)

        private fun finish(result: Result) {
            if (done) return
            done = true
            onResult(result)
            close()
        }

        fun close() {
            done = true
            handler.removeCallbacksAndMessages(null)
            view?.let {
                it.stopLoading()
                it.destroy()
            }
            view = null
        }
    }
}
