package com.lectra.app.web

import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.ByteArrayInputStream

/** Initial main-frame requests also need a check because WebView skips the navigation callback for POST. */
internal open class InstitutionWebViewClient(private val policy: BlackboardWebPolicy) : WebViewClient() {
    final override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
        if (!request.isForMainFrame || policy.isAllowedTopLevelNavigation(request.url.toString())) return null
        return WebResourceResponse("text/plain", "UTF-8", ByteArrayInputStream(ByteArray(0)))
    }
}
