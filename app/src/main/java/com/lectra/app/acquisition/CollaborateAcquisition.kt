package com.lectra.app.acquisition

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.lectra.app.web.BlackboardWebPolicy
import com.lectra.app.web.LectureLinks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/** What Collaborate's own page answered when Lectra asked for a recording's download. */
sealed interface OfferResult {
    /** The provider's download action produced this URL (kept in memory only, never logged or saved). */
    class Offered(val url: String) : OfferResult {
        override fun toString() = "Offered"
    }

    /** Collaborate's current flag for the recording is not `true` (or no such file). */
    data object Denied : OfferResult

    /** Blackboard asked the student to sign in again. */
    data object SignedOut : OfferResult

    /** The page or the menu did not appear in time. */
    data object NoAnswer : OfferResult
}

enum class OfferKind(val menuLabel: Regex) {
    RECORDING(Regex("^download recording$", RegexOption.IGNORE_CASE)),

    /** Caption/transcript file of the recording, when captions exist and downloads are allowed. */
    CAPTIONS(Regex("^download (closed )?captions?$", RegexOption.IGNORE_CASE)),
}

/**
 * Asks Collaborate, in the student's own Blackboard session, for the download
 * that its recordings page officially offers, exactly as the student would:
 * the course's Collaborate recordings page, the recording's menu, then
 * *Download recording*. It runs in an off-screen WebView so that the job can
 * get a fresh offer from the background service (first start, resume, expired
 * link) without any screen.
 *
 * It never reads the player's media requests, never alters `canDownload` and
 * never builds a URL itself: if Collaborate's current flag for the row is not
 * `true`, the answer is [OfferResult.Denied] and nothing is clicked.
 * The WebView has no JavaScript bridge; navigation keeps the host allowlist.
 */
object CollaborateOffer {
    private const val TIMEOUT_MS = 90_000L

    suspend fun request(context: Context, courseId: String, recordingId: String, kind: OfferKind): OfferResult {
        require(recordingId.matches(Regex("[a-fA-F0-9]{32}")))
        require(courseId.matches(Regex("_[0-9]+_1")))
        return withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { continuation ->
                val session = OfferSession(context.applicationContext, courseId, recordingId, kind) { result ->
                    if (continuation.isActive) continuation.resume(result)
                }
                continuation.invokeOnCancellation { Handler(Looper.getMainLooper()).post { session.close() } }
                session.start(TIMEOUT_MS)
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
private class OfferSession(
    private val context: Context,
    private val courseId: String,
    private val recordingId: String,
    private val kind: OfferKind,
    private val onResult: (OfferResult) -> Unit,
) {
    private val handler = Handler(Looper.getMainLooper())
    private var view: WebView? = null
    private var actionArmed = false
    private var done = false
    private var lastLocation = BlackboardWebPolicy.Location.BLACKBOARD
    private var lastLearnAuthenticated = false

    fun start(timeoutMs: Long) {
        val web = WebView(context)
        view = web
        // Off-screen: give the page a desktop-sized layout so Collaborate renders its table and menu.
        web.measure(
            View.MeasureSpec.makeMeasureSpec(WIDTH, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(HEIGHT, View.MeasureSpec.EXACTLY),
        )
        web.layout(0, 0, WIDTH, HEIGHT)
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            javaScriptCanOpenWindowsAutomatically = false
            safeBrowsingEnabled = true
            mediaPlaybackRequiresUserGesture = true
            // Collaborate hides its official download item on devices it classifies as mobile.
            userAgentString = DESKTOP_USER_AGENT
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)
        web.setDownloadListener { url, _, _, _, _ -> offer(url) }
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (!request.isForMainFrame) return false
                val url = request.url.toString()
                if (actionArmed && RecordingDownloadPolicy.isAllowedUrl(url) && !BlackboardWebPolicy.isAuthenticatedLearnPage(url) &&
                    !isRecordingList(url)
                ) {
                    offer(url)
                    return true
                }
                return !BlackboardWebPolicy.isAllowedTopLevelNavigation(url)
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (done) return
                lastLocation = BlackboardWebPolicy.classify(url)
                lastLearnAuthenticated = BlackboardWebPolicy.isAuthenticatedLearnPage(url)
                val uri = runCatching { java.net.URI(url) }.getOrNull() ?: return
                if (uri.host == LectureLinks.BLACKBOARD_HOST && uri.path?.endsWith(LAUNCH_SUFFIX) == true) {
                    // Learn shows Collaborate in an iframe: open that same launch as the page.
                    handler.postDelayed({
                        view.evaluateJavascript("(() => { const f = document.querySelector('iframe[name=\"collab-iframe\"]'); if (f && f.src) { location.assign(f.src); return 'go'; } return 'wait'; })()", null)
                    }, 1_500)
                    handler.postDelayed({
                        // The iframe can appear late; try once more.
                        if (!done && view.url?.let(::isRecordingList) != true) {
                            view.evaluateJavascript("(() => { const f = document.querySelector('iframe[name=\"collab-iframe\"]'); if (f && f.src) location.assign(f.src); })()", null)
                        }
                    }, 6_000)
                } else if (isRecordingList(url)) {
                    var attempts = 0
                    fun attempt() {
                        if (done) return
                        if (attempts++ >= 40) { finish(OfferResult.NoAnswer); return }
                        actionArmed = true
                        view.evaluateJavascript(downloadActionScript(recordingId, kind)) { raw ->
                            when (raw?.trim('"')) {
                                "clicked" -> handler.postDelayed({ finish(OfferResult.NoAnswer) }, 45_000)
                                "denied" -> { actionArmed = false; finish(OfferResult.Denied) }
                                else -> { actionArmed = false; handler.postDelayed(::attempt, 750) }
                            }
                        }
                    }
                    handler.postDelayed(::attempt, 1_200)
                }
            }
        }
        handler.postDelayed({ finish(if (signedOut()) OfferResult.SignedOut else OfferResult.NoAnswer) }, timeoutMs)
        web.loadUrl("https://${LectureLinks.BLACKBOARD_HOST}/ultra/courses/$courseId$LAUNCH_SUFFIX")
    }

    /** Navigation settled on a sign-in page, or on Learn outside Ultra (its sign-in route). */
    private fun signedOut(): Boolean =
        lastLocation == BlackboardWebPolicy.Location.MICROSOFT_AUTHENTICATION ||
            (lastLocation == BlackboardWebPolicy.Location.BLACKBOARD && !lastLearnAuthenticated)

    private fun offer(url: String) {
        if (actionArmed && !done && RecordingDownloadPolicy.isAllowedUrl(url)) finish(OfferResult.Offered(url))
    }

    private fun finish(result: OfferResult) {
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

    private companion object {
        const val WIDTH = 1280
        const val HEIGHT = 900
        const val LAUNCH_SUFFIX = "/outline/collab/launchRecordings"
    }
}

private fun isRecordingList(url: String): Boolean = runCatching {
    val uri = java.net.URI(url)
    uri.scheme == "https" && uri.host == BlackboardWebPolicy.COLLABORATE_LTI_HOST && uri.path == "/collab/ui/scheduler/recording"
}.getOrDefault(false)

private const val DESKTOP_USER_AGENT =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"

/**
 * Checks Collaborate's current flag for the row again, then clicks Collaborate's own menu item.
 * Reads no URL, token or cookie. Returns 'waiting', 'denied' or 'clicked'.
 */
internal fun downloadActionScript(id: String, kind: OfferKind = OfferKind.RECORDING): String {
    require(id.matches(Regex("[a-fA-F0-9]{32}")))
    val label = when (kind) {
        OfferKind.RECORDING -> "/^download recording$/i"
        OfferKind.CAPTIONS -> "/^download (closed )?captions?$/i"
    }
    val captionCheck = if (kind == OfferKind.CAPTIONS) {
        "if (!(rec.userSubtitles === true || rec.embeddedSubtitles === true || rec.asrSubtitles === true)) return 'denied';"
    } else {
        ""
    }
    return """
        (() => {
          const toggle = document.querySelector('#recording-$id-launch-dropdown-toggle');
          if (!toggle) return 'waiting';
          const row = toggle.closest('tr');
          if (!row) return 'waiting';
          let rec;
          try { const scope = window.angular && angular.element(row).scope(); rec = scope && (scope.recording || scope.row); } catch (e) {}
          if (!rec || rec.id !== '$id') return 'waiting';
          if (rec.canDownload !== true) return 'denied';
          $captionCheck
          if (!window.__lectraDownloadMenuOpened) {
            toggle.click();
            window.__lectraDownloadMenuOpened = true;
          }
          const item = [...row.querySelectorAll('a,button,[role="menuitem"]')]
            .find(x => $label.test((x.innerText || x.getAttribute('aria-label') || '').trim()));
          if (!item || item.getClientRects().length === 0) return 'waiting';
          item.click();
          return 'clicked';
        })()
    """.trimIndent()
}
