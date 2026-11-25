package com.lectra.app.web

import java.net.URI

/** Strict policy for top-level pages shown inside Lectra's WebView. */
object BlackboardWebPolicy {
    const val BLACKBOARD_HOME = "https://${LectureLinks.BLACKBOARD_HOST}/"
    const val BLACKBOARD_COURSES = "https://${LectureLinks.BLACKBOARD_HOST}/ultra/course"
    const val COLLABORATE_LTI_HOST = "au-lti.bbcollab.com"

    /**
     * Authentication hosts observed in the normal Microsoft Entra sign-in flow.
     * This is intentionally an exact-host list: new hosts are added only after
     * they are observed and reviewed. Subresources keep the browser's normal
     * same-origin/CSP protections; this list governs top-level navigation.
     */
    private val microsoftAuthenticationHosts = setOf(
        "login.microsoftonline.com",
        "login.microsoft.com",
        "device.login.microsoftonline.com",
        "login.live.com",
        "account.live.com",
    )

    enum class Location {
        BLACKBOARD,
        COLLABORATE,
        MICROSOFT_AUTHENTICATION,
        BLOCKED,
    }

    fun classify(url: String): Location {
        val uri = parseHttps(url) ?: return Location.BLOCKED
        return when (uri.host.lowercase()) {
            LectureLinks.BLACKBOARD_HOST -> Location.BLACKBOARD
            LectureLinks.COLLABORATE_HOST -> Location.COLLABORATE
            COLLABORATE_LTI_HOST -> Location.COLLABORATE
            in microsoftAuthenticationHosts -> Location.MICROSOFT_AUTHENTICATION
            else -> Location.BLOCKED
        }
    }

    fun isAllowedTopLevelNavigation(url: String): Boolean = classify(url) != Location.BLOCKED

    /**
     * Evidence that Blackboard Learn served an authenticated Ultra route.
     * This deliberately uses only the reviewed host and path. It does not
     * inspect cookies, DOM contents, query parameters, or redirect tokens.
     */
    fun isAuthenticatedLearnPage(url: String): Boolean {
        val uri = parseHttps(url) ?: return false
        if (!uri.host.equals(LectureLinks.BLACKBOARD_HOST, ignoreCase = true)) return false
        val path = uri.path.orEmpty()
        return path == "/ultra" || path.startsWith("/ultra/")
    }

    private fun parseHttps(url: String): URI? = try {
        val uri = URI(url)
        if (
            uri.scheme?.lowercase() != "https" ||
            uri.host.isNullOrBlank() ||
            uri.rawUserInfo != null ||
            (uri.port != -1 && uri.port != 443)
        ) {
            null
        } else {
            uri
        }
    } catch (_: Exception) {
        null
    }
}
