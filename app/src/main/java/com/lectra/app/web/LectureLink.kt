package com.lectra.app.web

import java.net.URI
import java.net.URISyntaxException
import java.util.Locale

/**
 * A lecture link the user is allowed to give Lectra.
 *
 * Collaborate playback links carry a short-lived `authToken` (a JWT valid for
 * about five minutes). That token is a temporary credential: it is never kept
 * in a [LectureLink], never displayed, logged, exported or persisted. Fresh
 * access is always obtained later through the user's own authenticated
 * Blackboard navigation.
 */
sealed interface LectureLink {

    /** Token-free URL that is safe to display. */
    val displayUrl: String

    /** A page on the institution's Blackboard Learn site. */
    data class BlackboardLearn(override val displayUrl: String) : LectureLink

    /** A Blackboard Collaborate recording, identified by its recording ID only. */
    data class CollaborateRecording(val host: String, val recordingId: String) : LectureLink {
        override val displayUrl: String
            get() = "https://$host$COLLABORATE_PLAYBACK_PATH$recordingId"
    }
}

/**
 * Validation of user-supplied lecture links.
 *
 * Everything that reaches this object (typed text, clipboard, Share menu) is
 * untrusted. Only https links on explicitly allowed hosts are accepted. Pure
 * Kotlin/JVM so it can be unit-tested without Android.
 */
object LectureLinks {

    /** Upper bound for a URL. Real links, including tokens, are far shorter. */
    const val MAX_URL_LENGTH = 2048

    /** Upper bound for shared text that is scanned for a link. */
    const val MAX_SHARED_TEXT_LENGTH = 8192

    enum class Problem {
        EMPTY,
        TOO_LONG,
        MALFORMED,
        NOT_HTTPS,
        WRONG_HOST,
        HAS_CREDENTIALS,
        CUSTOM_PORT,
        UNSUPPORTED_COLLABORATE_LINK,
    }

    sealed interface Result {
        /**
         * @property removedSensitiveData true when the input contained a query
         * string or fragment (for example an `authToken`) that was discarded.
         */
        data class Valid(val link: LectureLink, val removedSensitiveData: Boolean = false) : Result
        data class Invalid(val problem: Problem) : Result
    }

    /**
     * Validates [input] for the active institution's [hosts] (its Learn host
     * and Collaborate player hosts, exact match). Without an institution
     * ([hosts] null) every link is on a wrong host.
     */
    fun validate(input: String, hosts: com.lectra.app.institution.LinkHosts?): Result {
        val candidate = input.trim()
        if (candidate.isEmpty()) return Result.Invalid(Problem.EMPTY)
        if (candidate.length > MAX_URL_LENGTH) return Result.Invalid(Problem.TOO_LONG)
        if (candidate.any { it.isWhitespace() || it.isISOControl() }) {
            return Result.Invalid(Problem.MALFORMED)
        }

        val uri = try {
            URI(candidate)
        } catch (_: URISyntaxException) {
            return Result.Invalid(Problem.MALFORMED)
        }

        val scheme = uri.scheme?.lowercase(Locale.ROOT)
            ?: return Result.Invalid(Problem.MALFORMED)
        if (scheme != "https") return Result.Invalid(Problem.NOT_HTTPS)
        if (uri.isOpaque) return Result.Invalid(Problem.MALFORMED)
        if (uri.rawUserInfo != null) return Result.Invalid(Problem.HAS_CREDENTIALS)

        val host = uri.host?.lowercase(Locale.ROOT)
            ?: return Result.Invalid(Problem.MALFORMED)
        // Exact host match only: no subdomains, no look-alike hosts, no other institution.
        if (hosts == null || (host != hosts.learnHost && host !in hosts.collaborateHosts)) {
            return Result.Invalid(Problem.WRONG_HOST)
        }
        if (uri.port != -1 && uri.port != 443) return Result.Invalid(Problem.CUSTOM_PORT)

        return if (host in hosts.collaborateHosts) {
            parseCollaborate(uri, host)
        } else {
            val stripped = stripSensitiveQuery(candidate)
            Result.Valid(LectureLink.BlackboardLearn(stripped ?: candidate), stripped != null)
        }
    }

    /**
     * If [input] has a query parameter whose name looks like a credential
     * (token, auth, signature, key, session...), returns [input] without its
     * query string and fragment. Otherwise returns null. Works on any text,
     * valid URL or not, so rejected links are redacted too.
     */
    fun stripSensitiveQuery(input: String): String? {
        val queryStart = input.indexOf('?')
        if (queryStart < 0) return null
        val fragmentStart = input.indexOf('#', queryStart).let { if (it < 0) input.length else it }
        val query = input.substring(queryStart + 1, fragmentStart)
        val sensitive = query.split('&').any { param ->
            SENSITIVE_PARAM_NAME.containsMatchIn(param.substringBefore('='))
        }
        return if (sensitive) input.substring(0, queryStart) else null
    }

    /**
     * Keeps only the recording ID. The query string (which holds `authToken`)
     * and any fragment are dropped here and never copied anywhere.
     */
    private fun parseCollaborate(uri: URI, host: String): Result {
        val match = COLLABORATE_PLAYBACK_REGEX.matchEntire(uri.rawPath.orEmpty())
            ?: return Result.Invalid(Problem.UNSUPPORTED_COLLABORATE_LINK)
        val recordingId = match.groupValues[1].lowercase(Locale.ROOT)
        val hadExtras = uri.rawQuery != null || uri.rawFragment != null
        return Result.Valid(
            link = LectureLink.CollaborateRecording(host, recordingId),
            removedSensitiveData = hadExtras,
        )
    }

    /**
     * Extracts the first http(s) link from text received through the Share
     * menu (browsers often send "Page title https://…"). Returns null when the
     * text contains no link. The returned link still has to be [validate]d.
     */
    fun extractLink(sharedText: String?): String? {
        if (sharedText.isNullOrBlank()) return null
        val text = sharedText.take(MAX_SHARED_TEXT_LENGTH)
        val match = LINK_PATTERN.find(text) ?: return null
        return match.value.trimEnd(*TRAILING_PUNCTUATION)
    }

    private val SENSITIVE_PARAM_NAME =
        Regex("token|auth|sig|key|session|secret|password|code|ticket|jwt", RegexOption.IGNORE_CASE)

    private val LINK_PATTERN = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)
    private val TRAILING_PUNCTUATION = charArrayOf('.', ',', ';', ':', '!', '?', ')', ']', '}')

    // Observed format: 32 hexadecimal characters. Widen only with evidence.
    private val COLLABORATE_PLAYBACK_REGEX =
        Regex("""^${Regex.escape(COLLABORATE_PLAYBACK_PATH)}([0-9a-fA-F]{32})/?$""")
}

internal const val COLLABORATE_PLAYBACK_PATH = "/collab/ui/session/playback/load/"
