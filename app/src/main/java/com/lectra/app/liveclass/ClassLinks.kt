package com.lectra.app.liveclass

import java.net.URI

/** The class link format must identify a public page without carrying an access grant. */
object ClassLinks {
    const val MAX_LENGTH = 2048

    sealed interface Result {
        data class Valid(val url: String, val host: String) : Result
        data class Invalid(val message: String) : Result
    }

    private val HOST_LABEL = Regex("[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?")
    private val LOCAL_TLDS = setOf("local", "localhost", "localdomain", "test", "invalid", "example", "internal", "onion")
    private val LEARN_COURSE = Regex("/ultra/(?:course|courses/_[0-9]{1,12}_1/outline)/?")
    private val ZOOM_MEETING = Regex("/j/[0-9]{9,11}/?")
    private val TEAMS_MEETING = Regex("/meet/[0-9]{8,16}/?")

    fun validate(input: String?): Result {
        val text = input?.trim().orEmpty()
        if (text.isEmpty()) return Result.Invalid("Enter the class link.")
        if (text.length > MAX_LENGTH) return Result.Invalid("This link is too long.")
        if (text.any { it.isWhitespace() || it.isISOControl() }) return Result.Invalid("A link cannot contain spaces.")
        val uri = runCatching { URI(text) }.getOrNull() ?: return Result.Invalid("This is not a valid web link.")
        if (!uri.scheme.equals("https", ignoreCase = true)) return Result.Invalid("Only secure links (https://) are accepted.")
        if (uri.rawUserInfo != null) return Result.Invalid("A link with a user name or password is not accepted.")
        if (uri.port != -1 && uri.port != 443) return Result.Invalid("A link with a custom port is not accepted.")
        val host = uri.host?.lowercase()?.trimEnd('.') ?: return Result.Invalid("This link has no website address.")
        if (!isPublicHostName(host)) return Result.Invalid("This link does not point to a website name.")
        val path = uri.rawPath.orEmpty()
        if (uri.rawQuery != null || !isPermanentPath(host, path)) {
            return Result.Invalid("Use a permanent link without a passcode or invitation, or open the class from its Blackboard course.")
        }
        // Ignore browser fragments. They are never used for navigation or written to storage.
        return Result.Valid("https://$host$path", host)
    }

    fun normalize(url: String): String? = (validate(url) as? Result.Valid)?.url

    private fun isPermanentPath(host: String, path: String): Boolean = when {
        path.isEmpty() || path == "/" -> true
        host.endsWith(".blackboard.com") -> LEARN_COURSE.matches(path)
        host == "zoom.us" || host.endsWith(".zoom.us") -> ZOOM_MEETING.matches(path)
        host == "teams.microsoft.com" -> TEAMS_MEETING.matches(path)
        else -> false
    }

    internal fun isPublicHostName(host: String): Boolean {
        if (host.length > 253) return false
        val labels = host.split('.')
        if (labels.size < 2 || labels.any { !HOST_LABEL.matches(it) }) return false
        val tld = labels.last()
        return tld !in LOCAL_TLDS && tld.any { it.isLetter() } && !tld.matches(Regex("0x[0-9a-f]+"))
    }
}
