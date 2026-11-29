package com.lectra.app.institution

import java.net.URI
import java.net.URISyntaxException
import java.util.Locale

/**
 * Validation of the Blackboard address a student types for "Other
 * institution" (untrusted input). Only the host and a stable, token-free path
 * are kept as configuration: the query string and fragment (which may hold
 * temporary authentication parameters such as SAML or CAS tickets) are always
 * dropped and never stored. Pure Kotlin, unit-tested.
 */
object InstitutionUrl {
    const val MAX_INPUT_LENGTH = 512
    const val MAX_PATH_LENGTH = 160

    /** Longer path segments may be temporary data (tickets, session IDs): the path is then dropped. */
    private const val MAX_SEGMENT_LENGTH = 40

    enum class Problem {
        EMPTY,
        TOO_LONG,
        MALFORMED,
        NOT_HTTPS,
        HAS_CREDENTIALS,
        CUSTOM_PORT,

        /** An IP address, a single-label name (localhost), a non-ASCII or punycode name. */
        INVALID_HOST,

        /** A reserved or local top-level domain (.test, .local, .internal...). */
        RESERVED_HOST,

        /** A sign-in provider, Collaborate or Blackboard's own website: not an institution's Learn site. */
        NOT_A_LEARN_HOST,
    }

    sealed interface Result {
        /**
         * @property removedParameters the input had a query string or fragment, discarded.
         * @property pathDropped the input's path was not a stable address and was replaced by "/".
         */
        data class Valid(
            val host: String,
            val entryPath: String,
            val removedParameters: Boolean,
            val pathDropped: Boolean,
        ) : Result

        data class Invalid(val problem: Problem) : Result
    }

    /**
     * Validates [input]. A missing scheme means https (students often type
     * the bare host). [allowTestDomains] is true only for debug-build
     * fixtures, which use the reserved `.test` and `.example` domains.
     */
    fun validate(input: String, allowTestDomains: Boolean = false): Result {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return Result.Invalid(Problem.EMPTY)
        if (trimmed.length > MAX_INPUT_LENGTH) return Result.Invalid(Problem.TOO_LONG)
        if (trimmed.any { it.isWhitespace() || it.isISOControl() }) return Result.Invalid(Problem.MALFORMED)
        val candidate = if (SCHEME.containsMatchIn(trimmed)) trimmed else "https://$trimmed"

        val uri = try {
            URI(candidate)
        } catch (_: URISyntaxException) {
            return Result.Invalid(Problem.MALFORMED)
        }
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return Result.Invalid(Problem.MALFORMED)
        if (scheme != "https") return Result.Invalid(Problem.NOT_HTTPS)
        if (uri.isOpaque) return Result.Invalid(Problem.MALFORMED)
        if (uri.rawUserInfo != null) return Result.Invalid(Problem.HAS_CREDENTIALS)
        // java.net.URI leaves the host null for names it cannot parse (non-ASCII, underscores...).
        val rawHost = uri.host ?: return Result.Invalid(if (uri.rawAuthority.isNullOrEmpty()) Problem.MALFORMED else Problem.INVALID_HOST)
        if (uri.port != -1 && uri.port != 443) return Result.Invalid(Problem.CUSTOM_PORT)
        val host = when (val checked = checkHost(rawHost, allowTestDomains)) {
            is HostCheck.Ok -> checked.host
            is HostCheck.Bad -> return Result.Invalid(checked.problem)
        }
        if (isNotLearnHost(host)) return Result.Invalid(Problem.NOT_A_LEARN_HOST)

        val (path, dropped) = stablePath(uri.rawPath)
        return Result.Valid(
            host = host,
            entryPath = path,
            removedParameters = uri.rawQuery != null || uri.rawFragment != null,
            pathDropped = dropped,
        )
    }

    /**
     * Checks a sign-in host the student is asked to approve for one
     * institution (a navigation the allowlist stopped). Same rules as a Learn
     * host, except that it must not be Collaborate, Blackboard's own website
     * or the institution's Learn host itself.
     */
    fun validSignInHost(host: String?, learnHost: String, allowTestDomains: Boolean = false): String? {
        val checked = checkHost(host ?: return null, allowTestDomains) as? HostCheck.Ok ?: return null
        val h = checked.host
        if (h == learnHost || isCollaborate(h) || h in BLACKBOARD_WEBSITE || isAnthology(h)) return null
        return h
    }

    private sealed interface HostCheck {
        data class Ok(val host: String) : HostCheck
        data class Bad(val problem: Problem) : HostCheck
    }

    private fun checkHost(raw: String, allowTestDomains: Boolean): HostCheck {
        val host = raw.lowercase(Locale.ROOT).removeSuffix(".")
        if (host.startsWith("[") || IPV4.matches(host)) return HostCheck.Bad(Problem.INVALID_HOST)
        if (!DNS_NAME.matches(host)) return HostCheck.Bad(Problem.INVALID_HOST)
        // Punycode names can imitate another institution's name (homographs): not accepted.
        if (host.split('.').any { it.startsWith("xn--") }) return HostCheck.Bad(Problem.INVALID_HOST)
        val tld = host.substringAfterLast('.')
        if (tld in RESERVED_TLDS && !(allowTestDomains && tld in TEST_TLDS)) return HostCheck.Bad(Problem.RESERVED_HOST)
        return HostCheck.Ok(host)
    }

    private fun isNotLearnHost(host: String): Boolean =
        isCollaborate(host) || host in BLACKBOARD_WEBSITE || isAnthology(host) || host in SignInHosts.MICROSOFT || host in OTHER_IDENTITY_HOSTS

    private fun isCollaborate(host: String) = host == "bbcollab.com" || host.endsWith(".bbcollab.com")
    private fun isAnthology(host: String) = host == "anthology.com" || host.endsWith(".anthology.com")

    /** Keeps a short path made of safe characters only; anything doubtful becomes "/". */
    private fun stablePath(rawPath: String?): Pair<String, Boolean> {
        val path = rawPath.orEmpty()
        if (path.isEmpty() || path == "/") return "/" to false
        val segments = path.split('/').filter { it.isNotEmpty() }
        val safe = path.length <= MAX_PATH_LENGTH && SAFE_PATH.matches(path) && !path.contains("//") &&
            segments.none { it == "." || it == ".." || it.length > MAX_SEGMENT_LENGTH }
        return if (safe) path to false else "/" to true
    }

    private val SCHEME = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:")
    private val IPV4 = Regex("""^\d{1,3}(\.\d{1,3}){3}$""")
    private val DNS_NAME = Regex("""^(?=.{4,253}$)([a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z]{2,63}$""")
    private val SAFE_PATH = Regex("""^/[A-Za-z0-9._~/-]*$""")

    private val TEST_TLDS = setOf("test", "example")
    private val RESERVED_TLDS = TEST_TLDS + setOf("invalid", "localhost", "local", "internal", "intranet", "lan", "home", "corp", "arpa", "onion", "localdomain")

    /** Blackboard's (Anthology's) own public websites, not an institution's Learn. */
    private val BLACKBOARD_WEBSITE = setOf("blackboard.com", "www.blackboard.com", "help.blackboard.com", "community.blackboard.com")

    private val OTHER_IDENTITY_HOSTS = setOf("accounts.google.com", "okta.com", "www.okta.com", "auth0.com")
}
