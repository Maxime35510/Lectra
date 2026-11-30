package com.lectra.app.liveclass

import java.net.URI

/**
 * Validation of a class address the student types (Join class). The address
 * is untrusted input: it is bounded, must be an https web address on a
 * public host name, and may not carry a password, token or other credential
 * in its query (Lectra never stores credentials). Pure Kotlin, unit-tested.
 */
object ClassLinks {
    const val MAX_LENGTH = 2048

    sealed interface Result {
        data class Valid(val url: String, val host: String) : Result
        data class Invalid(val message: String) : Result
    }

    /**
     * Query parameter names that carry a credential or a temporary access
     * grant (Collaborate's `authToken`, meeting passcodes, signed links...).
     * Matched on the lowercase name, as a whole name or a word inside it.
     */
    private val CREDENTIAL_WORDS = listOf(
        "token", "auth", "jwt", "password", "passwd", "passcode", "pwd", "pass", "secret",
        "signature", "sig", "key", "session", "sessionid", "sid", "ticket", "credential", "otp", "code",
    )

    private val HOST_LABEL = Regex("[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?")

    fun validate(input: String?): Result {
        val text = input?.trim().orEmpty()
        if (text.isEmpty()) return Result.Invalid("Enter the class link.")
        if (text.length > MAX_LENGTH) return Result.Invalid("This link is too long.")
        if (text.any { it.isWhitespace() || it.isISOControl() }) return Result.Invalid("A link cannot contain spaces.")
        val uri = try {
            URI(text)
        } catch (_: Exception) {
            return Result.Invalid("This is not a valid web link.")
        }
        when (uri.scheme?.lowercase()) {
            "https" -> Unit
            "http" -> return Result.Invalid("Only secure links (https://) are accepted.")
            null -> return Result.Invalid("The link must start with https://.")
            else -> return Result.Invalid("Only web links (https://) are accepted.")
        }
        if (uri.rawUserInfo != null) return Result.Invalid("A link with a user name or password is not accepted.")
        if (uri.port != -1 && uri.port != 443) return Result.Invalid("A link with a custom port is not accepted.")
        val host = uri.host?.lowercase()?.trimEnd('.') ?: return Result.Invalid("This link has no website address.")
        if (!isPublicHostName(host)) return Result.Invalid("This link does not point to a website name.")
        val credential = credentialParameter(uri.rawQuery)
        if (credential != null) {
            return Result.Invalid(
                "This link contains a password or temporary access code ($credential). Lectra never stores credentials: " +
                    "use the class's permanent link, or open the class from Blackboard.",
            )
        }
        // The fragment is dropped; the rest is kept as typed (scheme and host in lowercase).
        val path = uri.rawPath.orEmpty()
        val query = uri.rawQuery?.let { "?$it" }.orEmpty()
        return Result.Valid("https://$host$path$query", host)
    }

    /** The validated address, or null. Used again when a stored address is read back. */
    fun normalize(url: String): String? = (validate(url) as? Result.Valid)?.url

    /** First query parameter whose name names a credential, or null. */
    internal fun credentialParameter(rawQuery: String?): String? {
        if (rawQuery.isNullOrEmpty()) return null
        return rawQuery.split('&').map { it.substringBefore('=') }.firstOrNull { raw ->
            val name = runCatching { java.net.URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw).lowercase()
            val words = name.split(Regex("[^a-z0-9]+|(?<=[a-z])(?=[0-9])")).filter { it.isNotEmpty() }
            CREDENTIAL_WORDS.any { w -> name == w || w in words || (w.length >= 5 && name.contains(w)) }
        }?.take(40)
    }

    /** A DNS name with at least two labels; never an IP address or a single-label name. */
    internal fun isPublicHostName(host: String): Boolean {
        if (host.length > 253) return false
        val labels = host.split('.')
        if (labels.size < 2 || labels.any { !HOST_LABEL.matches(it) }) return false
        // The last label of a public name is never all digits (rules out IPv4 literals).
        return !labels.last().all { it.isDigit() }
    }
}
