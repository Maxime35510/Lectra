package com.lectra.app.web

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient

/**
 * Checks a stored Blackboard session once at launch, so Home shows the real
 * state. It loads Blackboard's own "My Courses" page in an off-screen WebView
 * with the same rules as the visible browser (host allowlist, HTTPS only, no
 * JavaScript bridge) and reads only the URL where navigation settles: an Ultra
 * route proves the session, a sign-in page means it expired. Nothing is read
 * from the page.
 */
class SessionProbe(private val session: BlackboardSessionViewModel) {
    private val handler = Handler(Looper.getMainLooper())
    private var webView: WebView? = null
    private var pendingSignedOut = Runnable {}
    private var reported = false

    /** True when Blackboard cookies exist (their values are never read or exported). */
    fun hasStoredSession(): Boolean =
        runCatching { !CookieManager.getInstance().getCookie("https://${LectureLinks.BLACKBOARD_HOST}").isNullOrBlank() }.getOrDefault(false)

    @SuppressLint("SetJavaScriptEnabled")
    fun start(context: Context) {
        if (webView != null) return
        reported = false
        val view = WebView(context)
        webView = view
        view.settings.apply {
            // Blackboard Ultra only routes to its pages with JavaScript.
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            javaScriptCanOpenWindowsAutomatically = false
            safeBrowsingEnabled = true
        }
        view.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                request.isForMainFrame && !BlackboardWebPolicy.isAllowedTopLevelNavigation(request.url.toString())

            override fun onPageFinished(view: WebView, url: String) {
                val location = BlackboardWebPolicy.classify(url)
                val authenticated = BlackboardWebPolicy.isAuthenticatedLearnPage(url)
                // Conclude on the page where navigation settles: Ultra first loads its
                // page shell and only then redirects to sign-in when the session
                // expired, and sign-in pages may be a step of a silent single sign-on.
                handler.removeCallbacks(pendingSignedOut)
                pendingSignedOut = Runnable {
                    // Debug builds: where navigation settled (category only, never the URL).
                    if (com.lectra.app.BuildConfig.DEBUG) android.util.Log.i("LectraSession", "probe settled: $location authenticated=$authenticated")
                    finish {
                        when {
                            authenticated -> session.onPageFinished(location, true)
                            location == BlackboardWebPolicy.Location.BLOCKED -> session.onError()
                            location == BlackboardWebPolicy.Location.MICROSOFT_AUTHENTICATION -> session.onAuthenticationFailure()
                            else -> session.onPageFinished(location, false)
                        }
                    }
                }
                handler.postDelayed(pendingSignedOut, SETTLE_MS)
            }
        }
        session.onNavigationStarted(BlackboardWebPolicy.Location.BLACKBOARD)
        handler.postDelayed({ finish(session::onProbeInconclusive) }, TIMEOUT_MS)
        view.loadUrl(BlackboardWebPolicy.BLACKBOARD_COURSES)
    }

    /** Reports once, then releases the WebView outside the current callback. */
    private fun finish(report: () -> Unit) {
        if (webView == null || reported) return
        reported = true
        handler.removeCallbacksAndMessages(null)
        report()
        handler.post(::stop)
    }

    fun stop() {
        handler.removeCallbacksAndMessages(null)
        webView?.let {
            it.stopLoading()
            CookieManager.getInstance().flush()
            it.destroy()
        }
        webView = null
    }

    private companion object {
        const val TIMEOUT_MS = 30_000L
        const val SETTLE_MS = 6_000L
    }
}
