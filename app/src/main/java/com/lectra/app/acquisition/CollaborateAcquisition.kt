package com.lectra.app.acquisition

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.WebResourceRequest
import android.webkit.WebView
import com.lectra.app.web.InstitutionWebViewClient
import com.lectra.app.institution.Institution
import com.lectra.app.web.BlackboardWebPolicy
import com.lectra.app.web.WebSessions
import com.lectra.app.web.CollaborateLaunch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

enum class OfferKind(val menuLabel: Regex) {
    RECORDING(Regex("^download recording$", RegexOption.IGNORE_CASE)),

    /** Caption/transcript file of the recording, when captions exist and downloads are allowed. */
    CAPTIONS(Regex("^download (closed )?captions?$", RegexOption.IGNORE_CASE)),
}

/**
 * Discovery for [DownloadRoute.PROVIDER_DOWNLOAD_ACTION]. Asks Collaborate, in
 * the student's own Blackboard session, for the download
 * that its recordings page officially offers, exactly as the student would:
 * the course's Collaborate recordings page, the recording's menu, then
 * *Download recording*. It runs in an off-screen WebView so that the job can
 * get a fresh offer from the background service (first start, resume, expired
 * link) without any screen.
 *
 * It never reads the player's media requests, never alters `canDownload` and
 * never builds a URL itself: if Collaborate's current flag for the row is not
 * `true`, the answer is [DiscoveryResult.Denied] and nothing is clicked.
 * The WebView has no JavaScript bridge; it runs in the job's institution's
 * WebView profile and keeps that institution's host allowlist.
 */
object CollaborateOffer {
    private const val TIMEOUT_MS = 90_000L

    suspend fun request(context: Context, institution: Institution, courseId: String, recordingId: String, kind: OfferKind): DiscoveryResult {
        require(recordingId.matches(Regex("[a-fA-F0-9]{32}")))
        require(courseId.matches(Regex("_[0-9]+_1")))
        return withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { continuation ->
                val session = OfferSession(context.applicationContext, institution, courseId, recordingId, kind) { result ->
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
    private val institution: Institution,
    private val courseId: String,
    private val recordingId: String,
    private val kind: OfferKind,
    private val onResult: (DiscoveryResult) -> Unit,
) {
    private val handler = Handler(Looper.getMainLooper())
    private var view: WebView? = null
    private var actionArmed = false
    private var done = false
    private val policy = BlackboardWebPolicy(institution)
    private val downloadHosts = DownloadHosts.collaborateDownload(institution)
    private var lastLocation = BlackboardWebPolicy.Location.BLACKBOARD
    private var lastLearnAuthenticated = false
    private var listing = false
    private var attempts = 0

    fun start(timeoutMs: Long) {
        val web = WebSessions.create(context, institution)
        view = web
        // Off-screen: give the page a desktop-sized layout so Collaborate renders its table and menu.
        web.measure(
            View.MeasureSpec.makeMeasureSpec(WIDTH, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(HEIGHT, View.MeasureSpec.EXACTLY),
        )
        web.layout(0, 0, WIDTH, HEIGHT)
        // Collaborate hides its official download item on devices it classifies as mobile.
        web.settings.userAgentString = DESKTOP_USER_AGENT
        web.setDownloadListener { url, _, _, _, _ -> offer(url) }
        web.webViewClient = object : InstitutionWebViewClient(policy) {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (!request.isForMainFrame) return false
                val url = request.url.toString()
                if (actionArmed && downloadHosts.allows(url) && !policy.isAuthenticatedLearnPage(url) &&
                    !CollaborateLaunch.isRecordingList(url, policy)
                ) {
                    offer(url)
                    return true
                }
                return !policy.isAllowedTopLevelNavigation(url)
            }

            // The renderer crashed or was killed for memory: never let it take Lectra down.
            override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                handler.post { finish(DiscoveryResult.NoAnswer) }
                return true
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (done) return
                lastLocation = policy.classify(url)
                lastLearnAuthenticated = policy.isAuthenticatedLearnPage(url)
            }
        }
        handler.postDelayed({ finish(if (signedOut()) DiscoveryResult.SignedOut else DiscoveryResult.NoAnswer) }, timeoutMs)
        web.loadUrl(CollaborateLaunch.learnLaunchUrl(policy, courseId))
        handler.postDelayed(::follow, 1_000)
    }

    /**
     * Follows the page about once a second (onward LTI hops do not always report
     * onPageFinished): promotes Learn's Collaborate iframe, then, on the list,
     * starts asking Collaborate's own menu for the download.
     */
    private fun follow() {
        val web = view ?: return
        if (done) return
        when (CollaborateLaunch.kind(web.url, policy)) {
            CollaborateLaunch.PageKind.LEARN_LAUNCH -> web.evaluateJavascript(CollaborateLaunch.PROMOTE_FRAME_SCRIPT, null)
            CollaborateLaunch.PageKind.RECORDING_LIST -> if (!listing) {
                listing = true
                handler.postDelayed(::attempt, 1_200)
            }
            CollaborateLaunch.PageKind.OTHER -> Unit
        }
        if (!listing) handler.postDelayed(::follow, 1_000)
    }

    private fun attempt() {
        val web = view ?: return
        if (done) return
        if (attempts++ >= 40) {
            finish(DiscoveryResult.NoAnswer)
            return
        }
        actionArmed = true
        web.evaluateJavascript(downloadActionScript(recordingId, kind)) { raw ->
            when (raw?.trim('"')) {
                "clicked" -> handler.postDelayed({ finish(DiscoveryResult.NoAnswer) }, 45_000)
                "denied" -> {
                    actionArmed = false
                    finish(DiscoveryResult.Denied)
                }
                else -> {
                    actionArmed = false
                    handler.postDelayed(::attempt, 750)
                }
            }
        }
    }

    /** Navigation settled on a sign-in page, or on Learn outside Ultra (its sign-in route). */
    private fun signedOut(): Boolean =
        lastLocation == BlackboardWebPolicy.Location.SIGN_IN ||
            (lastLocation == BlackboardWebPolicy.Location.BLACKBOARD && !lastLearnAuthenticated)

    private fun offer(url: String) {
        if (actionArmed && !done && downloadHosts.allows(url)) {
            finish(DiscoveryResult.Found(AuthorizedSource(url, DownloadRoute.PROVIDER_DOWNLOAD_ACTION)))
        }
    }

    private fun finish(result: DiscoveryResult) {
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
    }
}

internal const val DESKTOP_USER_AGENT =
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
