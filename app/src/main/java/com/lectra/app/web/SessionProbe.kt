package com.lectra.app.web

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import com.lectra.app.institution.Institution
import com.lectra.app.institution.InstitutionEvidence

/**
 * Checks the active institution's stored Blackboard session (at launch and
 * after a switch), so Home shows the real state. It loads the institution's
 * own "My Courses" page in an off-screen WebView of the institution's profile,
 * with the same rules as the visible browser (the institution's host
 * allowlist, HTTPS only, no JavaScript bridge) and reads only the URL where
 * navigation settles: an authenticated Learn route proves the session, a
 * sign-in page means it expired. Nothing is read from the page.
 */
class SessionProbe(private val session: BlackboardSessionViewModel) {
    private val handler = Handler(Looper.getMainLooper())
    private var webView: WebView? = null
    private var pendingSignedOut = Runnable {}
    private var reported = false

    /** Institution being checked; reports for another (older) check are ignored. */
    var institutionId: String? = null
        private set
    private var current: Institution? = null

    /** True when [institution]'s profile holds Blackboard cookies (their values are never read or exported). */
    fun hasStoredSession(institution: Institution, sharedOwner: String?): Boolean = WebSessions.hasStoredSession(institution, sharedOwner)

    @SuppressLint("SetJavaScriptEnabled")
    fun start(context: Context, institution: Institution) {
        if (webView != null) stop()
        reported = false
        institutionId = institution.id
        current = institution
        val policy = BlackboardWebPolicy(institution)
        val app = context.applicationContext
        // Blackboard Ultra only routes to its pages with JavaScript.
        val view = WebSessions.create(context, institution)
        webView = view
        view.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                request.isForMainFrame && !policy.isAllowedTopLevelNavigation(request.url.toString())

            // The renderer crashed or was killed for memory: the check ends without an answer.
            override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                handler.post { finish(session::onProbeInconclusive) }
                return true
            }

            override fun onPageFinished(view: WebView, url: String) {
                val location = policy.classify(url)
                val platform = policy.authenticatedPlatform(url)
                val authenticated = platform != null
                if (platform != null) InstitutionEvidence.onAuthenticatedPage(app, institution, platform)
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
                            location == BlackboardWebPolicy.Location.SIGN_IN -> session.onAuthenticationFailure()
                            else -> session.onPageFinished(location, false)
                        }
                    }
                }
                handler.postDelayed(pendingSignedOut, SETTLE_MS)
            }
        }
        session.onNavigationStarted(BlackboardWebPolicy.Location.BLACKBOARD)
        handler.postDelayed({ finish(session::onProbeInconclusive) }, TIMEOUT_MS)
        view.loadUrl(policy.probeUrl)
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
            current?.let(WebSessions::flush)
            it.destroy()
        }
        webView = null
    }

    private companion object {
        const val TIMEOUT_MS = 30_000L
        const val SETTLE_MS = 6_000L
    }
}
