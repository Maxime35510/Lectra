package com.lectra.app.web

import java.net.URI
import java.net.URISyntaxException
import java.util.Locale

/**
 * Validation of user-supplied Blackboard links.
 *
 * Everything that reaches this object (typed text, clipboard, Share menu) is
 * untrusted. Only plain https links on the institution's Blackboard host are
 * accepted. Pure Kotlin/JVM so it can be unit-tested without Android.
 */
object BlackboardUrl {

    const val ALLOWED_HOST = "psbacademyedu.blackboard.com"

    /** Upper bound for a URL. Real Blackboard lecture links are far shorter. */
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
    }

    sealed interface Result {
        data class Valid(val url: String) : Result
        data class Invalid(val problem: Problem) : Result
    }

    fun validate(input: String): Result {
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
        // Exact match only: no subdomains, no look-alike hosts.
        if (host != ALLOWED_HOST) return Result.Invalid(Problem.WRONG_HOST)
        if (uri.port != -1 && uri.port != 443) return Result.Invalid(Problem.CUSTOM_PORT)

        return Result.Valid(candidate)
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

    private val LINK_PATTERN = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)
    private val TRAILING_PUNCTUATION = charArrayOf('.', ',', ';', ':', '!', '?', ')', ']', '}')
}
