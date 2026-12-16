package com.lectra.app.ui.web

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Message
import android.view.ViewGroup
import android.widget.FrameLayout
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SafeBrowsingResponse
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import com.lectra.app.web.InstitutionWebViewClient
import com.lectra.app.BuildConfig
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.doOnLayout
import com.lectra.app.R
import com.lectra.app.institution.Institution
import com.lectra.app.institution.InstitutionActions
import com.lectra.app.institution.InstitutionEvidence
import com.lectra.app.institution.InstitutionManager
import com.lectra.app.web.BlackboardWebPolicy
import com.lectra.app.web.BlackboardSessionViewModel
import com.lectra.app.web.WebSessions
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled") // Required by Blackboard and Microsoft; local file access is disabled.
@Composable
fun BlackboardBrowserScreen(
    /** The institution signed in here; the WebView uses its profile and only its hosts. */
    institution: Institution,
    initialUrl: String,
    sessionViewModel: BlackboardSessionViewModel,
    onClose: () -> Unit,
) {
    var webView by remember { mutableStateOf<WebView?>(null) }
    var loading by remember { mutableStateOf(true) }
    var securityMessage by remember { mutableStateOf<String?>(null) }
    // The institution as currently saved (a sign-in host the student approved is added to it).
    val registry by InstitutionManager.state.collectAsState()
    val live = registry?.find(institution.id) ?: institution
    val policy by rememberUpdatedState(remember(live) { BlackboardWebPolicy(live) })
    // A sign-in page outside the allowlist, waiting for the student's decision.
    // Its address stays in memory only (it may hold a sign-in request) and is never logged or saved.
    var pendingSignIn by remember { mutableStateOf<Pair<String, String>?>(null) }
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    val actions = remember { InstitutionActions(context) }
    val blockedText = stringResource(R.string.blackboard_navigation_blocked)

    BackHandler {
        val current = webView
        if (current?.canGoBack() == true) current.goBack() else onClose()
    }

    DisposableEffect(Unit) {
        onDispose {
            WebSessions.flush(institution)
            webView?.apply {
                stopLoading()
                clearHistory()
                destroy()
            }
            webView = null
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(live.name, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(
                            painter = painterResource(R.drawable.ic_arrow_back),
                            contentDescription = stringResource(R.string.close_browser),
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            securityMessage?.let { message ->
                Text(
                    text = message,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            pendingSignIn?.let { (host, target) ->
                SignInHostPrompt(
                    host = host,
                    institutionName = live.name,
                    onAllow = {
                        pendingSignIn = null
                        scope.launch {
                            if (actions.approveSignInHost(live, host)) {
                                securityMessage = null
                                webView?.loadUrl(target)
                            } else {
                                securityMessage = blockedText
                            }
                        }
                    },
                    onCancel = {
                        pendingSignIn = null
                        securityMessage = blockedText
                    },
                )
            }
            if (loading) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(8.dp),
                    verticalArrangement = Arrangement.Center,
                ) {
                    CircularProgressIndicator()
                }
            }
            AndroidView(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                factory = { context ->
                    // Remote inspection is limited to debuggable builds. Release
                    // builds never expose WebView contents through DevTools.
                    WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)
                    // The institution's own WebView profile: its cookies and storage only.
                    val configuredWebView = WebSessions.create(context, institution).apply {
                        val currentWebView = this
                        webView = this
                        settings.apply {
                            databaseEnabled = false
                            allowFileAccessFromFileURLs = false
                            allowUniversalAccessFromFileURLs = false
                            setSupportMultipleWindows(true)
                        }

                        webChromeClient = object : WebChromeClient() {
                            override fun onPermissionRequest(request: PermissionRequest) {
                                request.deny()
                            }

                            override fun onGeolocationPermissionsShowPrompt(
                                origin: String?,
                                callback: GeolocationPermissions.Callback,
                            ) {
                                callback.invoke(origin, false, false)
                            }

                            override fun onShowFileChooser(
                                webView: WebView?,
                                filePathCallback: ValueCallback<Array<Uri>>?,
                                fileChooserParams: FileChooserParams?,
                            ): Boolean {
                                filePathCallback?.onReceiveValue(null)
                                return true
                            }

                            override fun onCreateWindow(
                                view: WebView?,
                                isDialog: Boolean,
                                isUserGesture: Boolean,
                                resultMsg: Message?,
                            ): Boolean {
                                val parent = view ?: return false
                                val transport = resultMsg?.obj as? WebView.WebViewTransport
                                    ?: return false
                                if (!isUserGesture) return false

                                // Collaborate opens "Watch now" in a new window.
                                // A short-lived child receives the target, but the
                                // reviewed HTTPS URL is immediately moved into the
                                // main WebView. It is never logged or persisted.
                                // Refused when the opener's profile cannot be read: never in another profile.
                                val popup = WebSessions.createChild(context, parent) ?: return false
                                popup.webViewClient = object : InstitutionWebViewClient(policy) {
                                    override fun shouldOverrideUrlLoading(
                                        child: WebView,
                                        request: WebResourceRequest,
                                    ): Boolean {
                                        if (!request.isForMainFrame) return false
                                        val target = request.url.toString()
                                        if (policy.isAllowedTopLevelNavigation(target)) {
                                            parent.loadUrl(target)
                                        } else {
                                            securityMessage = context.getString(
                                                R.string.blackboard_navigation_blocked,
                                            )
                                            sessionViewModel.onError()
                                        }
                                        child.destroy()
                                        return true
                                    }

                                    override fun onRenderProcessGone(child: WebView, detail: RenderProcessGoneDetail): Boolean {
                                        child.destroy()
                                        return true
                                    }
                                }
                                transport.webView = popup
                                resultMsg.sendToTarget()
                                return true
                            }
                        }

                        webViewClient = object : InstitutionWebViewClient(policy) {
                            override fun shouldOverrideUrlLoading(
                                view: WebView,
                                request: WebResourceRequest,
                            ): Boolean {
                                if (!request.isForMainFrame) return false
                                val target = request.url.toString()
                                val location = policy.classify(target)
                                if (location == BlackboardWebPolicy.Location.BLOCKED) {
                                    // An institution the student added may sign in on its own identity
                                    // provider: the student decides, host by host, for this institution only.
                                    // A tested institution keeps its reviewed hosts only.
                                    val host = policy.signInHostToApprove(
                                        targetUrl = target,
                                        currentUrl = view.url,
                                        signedIn = sessionViewModel.state.value == com.lectra.app.web.BlackboardSessionState.CONNECTED,
                                        allowTestDomains = BuildConfig.DEBUG,
                                    )
                                    if (host != null) {
                                        pendingSignIn = host to target
                                        loading = false
                                    } else {
                                        securityMessage = context.getString(R.string.blackboard_navigation_blocked)
                                        sessionViewModel.onError()
                                    }
                                    return true
                                }
                                return false
                            }

                            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                                val location = policy.classify(url)
                                if (location == BlackboardWebPolicy.Location.BLOCKED) {
                                    view.stopLoading()
                                    loading = false
                                    securityMessage = context.getString(R.string.blackboard_navigation_blocked)
                                    sessionViewModel.onError()
                                    return
                                }
                                loading = true
                                securityMessage = null
                                sessionViewModel.onNavigationStarted(location)
                            }

                            override fun onPageFinished(view: WebView, url: String) {
                                loading = false
                                val platform = policy.authenticatedPlatform(url)
                                if (platform != null) InstitutionEvidence.onAuthenticatedPage(context, institution, platform)
                                sessionViewModel.onPageFinished(
                                    location = policy.classify(url),
                                    authenticatedLearnPage = platform != null,
                                )
                                WebSessions.flush(institution)
                            }

                            override fun onReceivedError(
                                view: WebView,
                                request: WebResourceRequest,
                                error: WebResourceError,
                            ) {
                                if (request.isForMainFrame) {
                                    loading = false
                                    securityMessage = context.getString(R.string.blackboard_load_error)
                                    sessionViewModel.onError()
                                }
                            }

                            override fun onReceivedHttpError(
                                view: WebView,
                                request: WebResourceRequest,
                                errorResponse: WebResourceResponse,
                            ) {
                                if (request.isForMainFrame && errorResponse.statusCode in setOf(401, 403)) {
                                    sessionViewModel.onAuthenticationFailure()
                                }
                            }

                            override fun onReceivedSslError(
                                view: WebView,
                                handler: SslErrorHandler,
                                error: SslError,
                            ) {
                                handler.cancel()
                                loading = false
                                securityMessage = context.getString(R.string.blackboard_tls_error)
                                sessionViewModel.onError()
                            }

                            override fun onSafeBrowsingHit(
                                view: WebView,
                                request: WebResourceRequest,
                                threatType: Int,
                                callback: SafeBrowsingResponse,
                            ) {
                                callback.backToSafety(true)
                                loading = false
                                securityMessage = context.getString(R.string.blackboard_unsafe_page)
                                sessionViewModel.onError()
                            }

                            override fun onRenderProcessGone(
                                view: WebView,
                                detail: RenderProcessGoneDetail,
                            ): Boolean {
                                view.destroy()
                                webView = null
                                loading = false
                                securityMessage = context.getString(R.string.blackboard_renderer_error)
                                sessionViewModel.onError()
                                return true
                            }
                        }

                        val safeInitialUrl = initialUrl.takeIf(policy::isAllowedTopLevelNavigation) ?: policy.homeUrl

                        // Blackboard sizes its main container with 100vh. Loading
                        // while AndroidView is still at its factory-time 0 px
                        // height makes Chromium resolve that container to 0 px,
                        // and Blackboard keeps the resulting clipped layout.
                        doOnLayout { laidOutView ->
                            if (laidOutView.width > 0 && laidOutView.height > 0) {
                                currentWebView.loadUrl(safeInitialUrl)
                            }
                        }
                    }
                    FrameLayout(context).apply {
                        addView(
                            configuredWebView,
                            FrameLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT,
                            ),
                        )
                    }
                },
            )
        }
    }
}

/**
 * The sign-in moved to a host that is not in this institution's allowlist:
 * the student decides. Shown only for an institution the student added; the
 * host is approved for that institution alone (Settings › Edit institution
 * lists and resets them).
 */
@Composable
private fun SignInHostPrompt(host: String, institutionName: String, onAllow: () -> Unit, onCancel: () -> Unit) {
    androidx.compose.material3.Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Allow this sign-in page?", style = MaterialTheme.typography.titleSmall)
            Text(
                "Sign-in continues on $host. Lectra opens only the pages you allow for $institutionName. " +
                    "Allow it only if it is your institution's official sign-in page. Lectra never reads your password.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onAllow) { Text("Allow and continue") }
                OutlinedButton(onClick = onCancel) { Text("Cancel") }
            }
        }
    }
}
