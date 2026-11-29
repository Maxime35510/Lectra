package com.lectra.app.web

import com.lectra.app.institution.Institution
import com.lectra.app.institution.LearnPlatform
import java.net.URI

/**
 * Strict policy for top-level pages shown inside Lectra's WebViews, built
 * from one institution's profile: its Learn host, its reviewed (and
 * student-approved) sign-in hosts and its Collaborate regions, all exact host
 * names. Another institution's hosts are never allowed by this policy, so a
 * WebView of one institution cannot be led to another institution's site.
 * Subresources keep the browser's normal same-origin and CSP protections;
 * this policy governs top-level navigation, redirects included.
 */
class BlackboardWebPolicy(val institution: Institution) {
    val learnHost: String = institution.learnHost
    private val signInHosts = institution.signInHosts.map { it.lowercase() }.toSet()
    private val collaborateHosts = institution.regions.flatMap { listOf(it.playerHost, it.ltiHost) }.toSet()

    /** Collaborate player hosts (recording playback pages). */
    val playerHosts: Set<String> = institution.regions.map { it.playerHost }.toSet()

    /** Collaborate LTI hosts (recordings list inside Learn). */
    val ltiHosts: Set<String> = institution.regions.map { it.ltiHost }.toSet()

    /** The institution's sign-in or home page (stable, token-free). */
    val homeUrl: String = institution.homeUrl

    /** "My Courses" of Learn Ultra: the catalog's and the session check's page. */
    val coursesUrl: String = "https://$learnHost/ultra/course"

    /** Page the session check loads: Ultra's My Courses, Original's portal, or the home page when not known yet. */
    val probeUrl: String = when (institution.platform) {
        LearnPlatform.ULTRA -> coursesUrl
        LearnPlatform.ORIGINAL -> "https://$learnHost/webapps/portal/execute/defaultTab"
        LearnPlatform.UNKNOWN -> "https://$learnHost/"
    }

    enum class Location {
        BLACKBOARD,
        COLLABORATE,

        /** A sign-in page of the institution's identity provider. */
        SIGN_IN,
        BLOCKED,
    }

    fun classify(url: String): Location {
        val uri = parseHttps(url) ?: return Location.BLOCKED
        val host = uri.host.lowercase()
        return when {
            host == learnHost -> Location.BLACKBOARD
            host in collaborateHosts -> Location.COLLABORATE
            host in signInHosts -> Location.SIGN_IN
            else -> Location.BLOCKED
        }
    }

    fun isAllowedTopLevelNavigation(url: String): Boolean = classify(url) != Location.BLOCKED

    /**
     * Evidence that Blackboard Learn served an authenticated page: an Ultra
     * route (`/ultra`, tested), or, for an institution not known to use Ultra,
     * an Original route of the portal (designed for, not tested). Only the
     * host and path are used: no cookie, DOM, query or redirect token.
     */
    fun isAuthenticatedLearnPage(url: String): Boolean = authenticatedPlatform(url) != null

    /** The Learn experience an authenticated page shows, or null when the page is not one. */
    fun authenticatedPlatform(url: String): LearnPlatform? {
        val uri = parseHttps(url) ?: return null
        if (!uri.host.equals(learnHost, ignoreCase = true)) return null
        val path = uri.path.orEmpty()
        val ultra = path == "/ultra" || path.startsWith("/ultra/")
        val original = ORIGINAL_AUTHENTICATED.any { path.startsWith(it) }
        return when (institution.platform) {
            LearnPlatform.ULTRA -> LearnPlatform.ULTRA.takeIf { ultra }
            LearnPlatform.ORIGINAL -> LearnPlatform.ORIGINAL.takeIf { original }
            LearnPlatform.UNKNOWN -> when {
                ultra -> LearnPlatform.ULTRA
                original -> LearnPlatform.ORIGINAL
                else -> null
            }
        }
    }

    /**
     * The host the student may be asked to approve as a sign-in page of this
     * institution, or null. Only for an institution the student added (a
     * tested profile keeps its reviewed hosts), only while not signed in
     * (sign-in in progress), only for a navigation leaving a page of this
     * institution (its Learn site or an allowed sign-in page), and only for a
     * valid public host ([com.lectra.app.institution.InstitutionUrl.validSignInHost]).
     * A link in a course, once signed in, is never offered.
     */
    fun signInHostToApprove(targetUrl: String, currentUrl: String?, signedIn: Boolean, allowTestDomains: Boolean = false): String? {
        if (institution.knownProfile != null || signedIn) return null
        val target = parseHttps(targetUrl) ?: return null
        if (classify(targetUrl) != Location.BLOCKED) return null
        val from = currentUrl?.let(::classify)
        if (from != Location.BLACKBOARD && from != Location.SIGN_IN) return null
        return com.lectra.app.institution.InstitutionUrl.validSignInHost(target.host, learnHost, allowTestDomains)
    }

    /** True when [url] is on this institution's Learn host with exactly [path]. */
    fun isLearnPath(url: String?, path: String): Boolean {
        val uri = url?.let(::parseHttps) ?: return false
        return uri.host.equals(learnHost, ignoreCase = true) && uri.path == path
    }

    companion object {
        /** Learn Original pages shown only to a signed-in user (the sign-in page is `/webapps/login/`). */
        private val ORIGINAL_AUTHENTICATED = listOf("/webapps/portal/", "/webapps/blackboard/")

        internal fun parseHttps(url: String): URI? = try {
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
}
