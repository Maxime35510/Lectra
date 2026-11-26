package com.lectra.app.acquisition

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.lectra.app.model.Availability
import com.lectra.app.model.BlackboardRecording
import com.lectra.app.web.BlackboardWebPolicy
import com.lectra.app.web.LectureLinks

/** Drives Collaborate's visible Download recording action, never its playback media requests. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun CollaborateAcquisition(
    recording: BlackboardRecording,
    onDownloadOffered: (String) -> Unit,
    onError: (String) -> Unit,
) {
    val handler = remember { Handler(Looper.getMainLooper()) }
    val id = recording.id
    DisposableEffect(Unit) { onDispose { handler.removeCallbacksAndMessages(null) } }
    AndroidView(
        modifier = Modifier.height(1.dp),
        factory = { context ->
            require(recording.authorizedDownload == Availability.AVAILABLE)
            require(id.matches(Regex("[a-fA-F0-9]{32}")))
            require(recording.courseId.matches(Regex("_[0-9]+_1")))
            WebView(context).apply {
                var actionArmed = false
                var delivered = false
                fun offer(url: String) {
                    if (actionArmed && !delivered && RecordingDownloadPolicy.isAllowedUrl(url)) {
                        delivered = true
                        onDownloadOffered(url)
                    }
                }
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                settings.javaScriptCanOpenWindowsAutomatically = false
                // Collaborate hides its official download action on mobile.
                settings.userAgentString = DESKTOP_USER_AGENT
                CookieManager.getInstance().setAcceptCookie(true)
                CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                setDownloadListener { url, _, _, _, _ -> offer(url) }
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        if (!request.isForMainFrame) return false
                        val url = request.url.toString()
                        if (actionArmed && RecordingDownloadPolicy.isAllowedUrl(url)) {
                            offer(url)
                            return true
                        }
                        return !BlackboardWebPolicy.isAllowedTopLevelNavigation(url)
                    }

                    override fun onPageFinished(view: WebView, url: String) {
                        val uri = runCatching { java.net.URI(url) }.getOrNull() ?: return
                        if (uri.host == LectureLinks.BLACKBOARD_HOST && uri.path?.endsWith("/outline/collab/launchRecordings") == true) {
                            handler.postDelayed({
                                view.evaluateJavascript("(() => { const f = document.querySelector('iframe[name=\"collab-iframe\"]'); if (f?.src) location.assign(f.src); })()", null)
                            }, 1200)
                        } else if (uri.host == BlackboardWebPolicy.COLLABORATE_LTI_HOST && uri.path == "/collab/ui/scheduler/recording") {
                            var attempts = 0
                            fun attempt() {
                                if (attempts++ >= 40) { onError("Collaborate did not show the recording download option."); return }
                                actionArmed = true
                                view.evaluateJavascript(downloadActionScript(id)) { result ->
                                    when (result.trim('"')) {
                                        "clicked" -> handler.postDelayed({ if (!delivered) onError("Collaborate did not provide a download file.") }, 45_000)
                                        "denied" -> { actionArmed = false; onError("Collaborate does not allow this recording to be downloaded.") }
                                        else -> { actionArmed = false; handler.postDelayed(::attempt, 750) }
                                    }
                                }
                            }
                            handler.postDelayed(::attempt, 1200)
                        }
                    }
                }
                loadUrl("https://${LectureLinks.BLACKBOARD_HOST}/ultra/courses/${recording.courseId}/outline/collab/launchRecordings")
            }
        },
        onRelease = { it.stopLoading(); it.destroy() },
    )
}

private const val DESKTOP_USER_AGENT =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"

/** Checks Collaborate's current flag again before clicking its own menu action. No URL is read. */
internal fun downloadActionScript(id: String): String {
    require(id.matches(Regex("[a-fA-F0-9]{32}")))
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
          if (!window.__lectraDownloadMenuOpened) {
            toggle.click();
            window.__lectraDownloadMenuOpened = true;
          }
          const item = [...row.querySelectorAll('a,button,[role="menuitem"]')]
            .find(x => /download recording/i.test((x.innerText || x.getAttribute('aria-label') || '').trim()));
          if (!item || item.getClientRects().length === 0) return 'waiting';
          item.click();
          return 'clicked';
        })()
    """.trimIndent()
}
