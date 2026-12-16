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
import org.json.JSONTokener
import kotlin.coroutines.resume

/**
 * Discovery for [DownloadRoute.INSTITUTION_AUTHORIZED_PLAYBACK] (Phase 7.6).
 *
 * In the student's own signed-in Blackboard session, in an off-screen WebView,
 * it does what the student does to watch a recording: the course's Collaborate
 * recordings page, the recording's own *Watch now*, then Collaborate's player.
 * It then takes the media address that the player itself received for that
 * recording and hands it to the existing download engine.
 *
 * Access controls kept: only a recording the student can open (signed in,
 * course member); the player address must carry this recording's ID; the
 * media must be a plain MP4 on Collaborate's recording CDN, never encrypted
 * (EME/DRM) or segmented (MediaSource). `canDownload` is never read or changed
 * here, no URL or token is built, stored, logged or replayed: each request
 * opens the player again for a fresh address. The player is kept silent:
 * playback is refused in the page and every media element is muted.
 */
object CollaboratePlayerSource {
    private const val TIMEOUT_MS = 90_000L

    suspend fun request(context: Context, institution: Institution, courseId: String, recordingId: String): DiscoveryResult {
        // Only an institution with a written authorization has player media hosts at all.
        if (InstitutionPolicies.forInstitution(institution) == null) return DiscoveryResult.Denied
        require(recordingId.matches(Regex("[a-fA-F0-9]{32}")))
        require(courseId.matches(Regex("_[0-9]+_1")))
        return withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { continuation ->
                val session = PlayerSession(context.applicationContext, institution, courseId, recordingId.lowercase()) { result ->
                    if (continuation.isActive) continuation.resume(result)
                }
                continuation.invokeOnCancellation { Handler(Looper.getMainLooper()).post { session.close() } }
                session.start(TIMEOUT_MS)
            }
        }
    }

    /**
     * Mutes every media element and refuses playback in the page (run often on
     * the player page). Then reports the first video's state: 'wait', 'drm',
     * 'segmented', or 'src:' followed by its address (kept in memory only).
     */
    internal const val MEDIA_SCRIPT = """(() => {
  if (!window.__lectraSilent) {
    window.__lectraSilent = true;
    HTMLMediaElement.prototype.play = function () { this.muted = true; this.volume = 0; return Promise.reject(new DOMException('', 'NotAllowedError')); };
  }
  document.querySelectorAll('video,audio').forEach(m => { m.muted = true; m.volume = 0; m.autoplay = false; if (!m.paused) m.pause(); });
  const v = document.querySelector('video');
  if (!v) return 'wait';
  if (v.mediaKeys) return 'drm';
  const src = v.currentSrc || v.src || '';
  if (!src) return 'wait';
  if (src.startsWith('blob:') || src.startsWith('mediasource:')) return 'segmented';
  return 'src:' + src; })()"""

    /** Stops the player's own buffering once the address is known. */
    internal const val STOP_SCRIPT = """(() => { document.querySelectorAll('video,audio').forEach(m => { m.pause(); m.muted = true; m.removeAttribute('src'); m.load(); }); })()"""

    /**
     * Checks the recording's own row before Watch now: 'ok', 'missing',
     * 'restricted', or while the row is on another page of Collaborate's list,
     * 'wait' or 'paging' ([CollaborateLaunch.seekScript]), then 'absent' once
     * every page was shown without it. Reads no link or token.
     */
    internal fun rowScript(id: String): String {
        require(id.matches(Regex("[a-f0-9]{32}")))
        return """
            (() => { const t = document.querySelector('#recording-$id-launch-dropdown-toggle');
              if (!t) return ${CollaborateLaunch.seekScript(id)};
              const row = t.closest('tr');
              let rec;
              try { const sc = window.angular && angular.element(row).scope(); rec = sc && (sc.recording || sc.row); } catch (e) { }
              if (!rec || String(rec.id).toLowerCase() !== '$id') return 'missing';
              if (rec.restricted === true) return 'restricted';
              return 'ok'; })()
        """.trimIndent()
    }

}

@SuppressLint("SetJavaScriptEnabled")
private class PlayerSession(
    private val context: Context,
    private val institution: Institution,
    private val courseId: String,
    private val recordingId: String,
    private val onResult: (DiscoveryResult) -> Unit,
) {
    private val handler = Handler(Looper.getMainLooper())
    private var view: WebView? = null
    private var done = false
    private val policy = BlackboardWebPolicy(institution)
    private var lastLocation = BlackboardWebPolicy.Location.BLACKBOARD
    private var lastLearnAuthenticated = false
    private var clicks = 0
    private var lastClickAt = 0L
    private var rowChecked = false

    fun start(timeoutMs: Long) {
        val web = WebSessions.create(context, institution)
        view = web
        web.measure(
            View.MeasureSpec.makeMeasureSpec(WIDTH, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(HEIGHT, View.MeasureSpec.EXACTLY),
        )
        web.layout(0, 0, WIDTH, HEIGHT)
        web.settings.apply {
            // Collaborate opens its player with window.open() after Watch now;
            // with a single window, that address loads in this same WebView.
            javaScriptCanOpenWindowsAutomatically = true
            setSupportMultipleWindows(false)
            userAgentString = DESKTOP_USER_AGENT
        }
        // No file is ever accepted from a download prompt in this session.
        web.setDownloadListener { _, _, _, _, _ -> }
        web.webViewClient = object : InstitutionWebViewClient(policy) {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (!request.isForMainFrame) return false
                val url = request.url.toString()
                val player = CollaborateLaunch.playerRecordingId(url, policy)
                if (player != null && player != recordingId) {
                    // The player opened for another recording: never take its media.
                    finish(DiscoveryResult.NoAnswer)
                    return true
                }
                return !policy.isAllowedTopLevelNavigation(url)
            }

            override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                if (CollaborateLaunch.isPlayerPage(url, policy)) view.evaluateJavascript(CollaboratePlayerSource.MEDIA_SCRIPT, null)
            }

            override fun onPageCommitVisible(view: WebView, url: String) {
                if (CollaborateLaunch.isPlayerPage(url, policy)) view.evaluateJavascript(CollaboratePlayerSource.MEDIA_SCRIPT, null)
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
        handler.postDelayed(::follow, POLL_MS)
    }

    /** Follows the page (onward hops do not always report onPageFinished). */
    private fun follow() {
        val web = view ?: return
        if (done) return
        val url = web.url
        when {
            CollaborateLaunch.isPlayerPage(url, policy) -> {
                if (CollaborateLaunch.playerRecordingId(url, policy).let { it != null && it != recordingId }) return finish(DiscoveryResult.NoAnswer)
                web.evaluateJavascript(CollaboratePlayerSource.MEDIA_SCRIPT) { raw -> onMedia(raw) }
            }
            CollaborateLaunch.kind(url, policy) == CollaborateLaunch.PageKind.LEARN_LAUNCH ->
                web.evaluateJavascript(CollaborateLaunch.PROMOTE_FRAME_SCRIPT, null)
            CollaborateLaunch.isRecordingList(url, policy) -> onList(web)
        }
        handler.postDelayed(::follow, POLL_MS)
    }

    private fun onList(web: WebView) {
        val now = android.os.SystemClock.elapsedRealtime()
        if (clicks > 0 && now - lastClickAt < CLICK_GRACE_MS) return
        if (clicks >= MAX_CLICKS) return finish(DiscoveryResult.NoAnswer)
        if (!rowChecked) {
            web.evaluateJavascript(CollaboratePlayerSource.rowScript(recordingId)) { raw ->
                when (raw?.trim('"')) {
                    "ok" -> rowChecked = true
                    "restricted" -> finish(DiscoveryResult.Refused("Collaborate marks this recording as restricted, so Lectra will not download it."))
                    "absent" -> finish(DiscoveryResult.Refused("Collaborate no longer lists this recording in its module. Refresh Courses, then choose the recording again."))
                }
            }
            return
        }
        web.evaluateJavascript(CollaborateLaunch.watchNowScript(recordingId, click = false)) { state ->
            if (done || state?.trim('"') != "ready") return@evaluateJavascript
            web.evaluateJavascript(CollaborateLaunch.watchNowScript(recordingId, click = true)) { clicked ->
                if (clicked?.trim('"') == "clicked") {
                    clicks++
                    lastClickAt = android.os.SystemClock.elapsedRealtime()
                }
            }
        }
    }

    private fun onMedia(raw: String?) {
        if (done) return
        val value = runCatching { JSONTokener(raw).nextValue() as? String }.getOrNull() ?: return
        when {
            value == "drm" -> finish(DiscoveryResult.Refused("This recording is protected (DRM), so Lectra will not download it."))
            value == "segmented" -> finish(DiscoveryResult.Refused("This recording is streamed in protected segments, so Lectra will not download it."))
            value.startsWith("src:") -> {
                val src = value.removePrefix("src:")
                view?.evaluateJavascript(CollaboratePlayerSource.STOP_SCRIPT, null)
                if (DownloadHosts.isPlayerMp4(src, institution)) {
                    finish(DiscoveryResult.Found(AuthorizedSource(src, DownloadRoute.INSTITUTION_AUTHORIZED_PLAYBACK)))
                } else {
                    finish(DiscoveryResult.Refused("Collaborate's player did not provide a plain recording file, so Lectra will not download it."))
                }
            }
        }
    }

    private fun signedOut(): Boolean =
        lastLocation == BlackboardWebPolicy.Location.SIGN_IN ||
            (lastLocation == BlackboardWebPolicy.Location.BLACKBOARD && !lastLearnAuthenticated)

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
            it.evaluateJavascript(CollaboratePlayerSource.STOP_SCRIPT, null)
            it.stopLoading()
            it.loadUrl("about:blank")
            it.destroy()
        }
        view = null
    }

    private companion object {
        const val WIDTH = 1280
        const val HEIGHT = 900
        const val POLL_MS = 500L
        const val CLICK_GRACE_MS = 10_000L
        const val MAX_CLICKS = 3
    }
}
