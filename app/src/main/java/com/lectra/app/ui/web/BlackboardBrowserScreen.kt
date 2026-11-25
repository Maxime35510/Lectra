package com.lectra.app.ui.web

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Message
import android.view.ViewGroup
import android.widget.FrameLayout
import android.webkit.CookieManager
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
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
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
import com.lectra.app.web.BlackboardWebPolicy
import com.lectra.app.web.BlackboardSessionViewModel

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled") // Required by Blackboard and Microsoft; local file access is disabled.
@Composable
fun BlackboardBrowserScreen(
    initialUrl: String,
    sessionViewModel: BlackboardSessionViewModel,
    onClose: () -> Unit,
) {
    var webView by remember { mutableStateOf<WebView?>(null) }
    var loading by remember { mutableStateOf(true) }
    var securityMessage by remember { mutableStateOf<String?>(null) }

    BackHandler {
        val current = webView
        if (current?.canGoBack() == true) current.goBack() else onClose()
    }

    DisposableEffect(Unit) {
        onDispose {
            CookieManager.getInstance().flush()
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
                title = { Text(stringResource(R.string.blackboard_browser_title)) },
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
                    val configuredWebView = WebView(context).apply {
                        val currentWebView = this
                        webView = this
                        settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            databaseEnabled = false
                            allowFileAccess = false
                            allowContentAccess = false
                            allowFileAccessFromFileURLs = false
                            allowUniversalAccessFromFileURLs = false
                            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            javaScriptCanOpenWindowsAutomatically = false
                            setSupportMultipleWindows(true)
                            mediaPlaybackRequiresUserGesture = true
                            safeBrowsingEnabled = true
                            cacheMode = WebSettings.LOAD_DEFAULT
                        }

                        CookieManager.getInstance().apply {
                            setAcceptCookie(true)
                            // Some institution-managed SSO journeys use cross-site cookies.
                            // They remain private to Lectra's WebView profile.
                            setAcceptThirdPartyCookies(currentWebView, true)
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
                                val popup = WebView(context)
                                popup.webViewClient = object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(
                                        child: WebView,
                                        request: WebResourceRequest,
                                    ): Boolean {
                                        if (!request.isForMainFrame) return false
                                        val target = request.url.toString()
                                        if (BlackboardWebPolicy.isAllowedTopLevelNavigation(target)) {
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
                                }
                                transport.webView = popup
                                resultMsg.sendToTarget()
                                return true
                            }
                        }

                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(
                                view: WebView,
                                request: WebResourceRequest,
                            ): Boolean {
                                if (!request.isForMainFrame) return false
                                val location = BlackboardWebPolicy.classify(request.url.toString())
                                if (location == BlackboardWebPolicy.Location.BLOCKED) {
                                    securityMessage = context.getString(R.string.blackboard_navigation_blocked)
                                    sessionViewModel.onError()
                                    return true
                                }
                                return false
                            }

                            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                                loading = true
                                securityMessage = null
                                sessionViewModel.onNavigationStarted(BlackboardWebPolicy.classify(url))
                            }

                            override fun onPageFinished(view: WebView, url: String) {
                                loading = false
                                sessionViewModel.onPageFinished(
                                    location = BlackboardWebPolicy.classify(url),
                                    authenticatedLearnPage = BlackboardWebPolicy.isAuthenticatedLearnPage(url),
                                )
                                CookieManager.getInstance().flush()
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

                        val safeInitialUrl = initialUrl.takeIf(
                            BlackboardWebPolicy::isAllowedTopLevelNavigation,
                        ) ?: BlackboardWebPolicy.BLACKBOARD_HOME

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
