package com.lectra.app.util

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** Readable module names: "XY T100 ABC123IT Example Studies FT" → "Example Studies" (fictional example). */
object ModuleNames {
    private val CODE = Regex("^(?=.*\\d)[A-Z0-9-]+$|^[A-Z]{1,4}$")
    private val MODE = setOf("FT", "PT")

    fun short(fullName: String): String {
        val words = fullName.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val start = words.indexOfFirst { !CODE.matches(it) }.takeIf { it >= 0 } ?: return fullName.trim()
        var end = words.size
        while (end > start + 1 && words[end - 1] in MODE) end--
        return words.subList(start, end).joinToString(" ").ifBlank { fullName.trim() }
    }
}

/**
 * Collaborate titles start with the whole module name ("CU T999 PSB901XY
 * Distributed Systems FT / recording_4"): in a list every row was
 * cut to the same prefix. Lists show the recording's own part (Phase 7.8).
 */
object RecordingTitles {
    fun short(title: String): String = title.substringAfterLast(" / ").trim().ifBlank { title.trim() }

    /** "recording_4 · Distributed Systems" for a Blackboard title, else the title itself. */
    fun withModule(title: String, module: String?): String {
        val short = short(title)
        val name = module?.let(ModuleNames::short)?.takeIf { it.isNotBlank() && short != title.trim() } ?: return short
        return "$short · $name"
    }
}

/** An e-mail address that wraps after "@" rather than in the middle of a word. */
object EmailDisplay {
    fun wrappable(email: String): String = email.replace("@", "@\u200B")
}

/** "Just now", "5 min ago", "Yesterday", "3 days ago", "24 Nov". */
object RelativeTime {
    fun format(thenMs: Long, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val diff = nowMs - thenMs
        // A clock a few seconds behind still means "just now".
        if (diff < 0) return if (diff > -60_000) "Just now" else dayMonth(thenMs, zone)
        val minutes = diff / 60_000
        val days = ChronoUnit.DAYS.between(
            Instant.ofEpochMilli(thenMs).atZone(zone).toLocalDate(),
            Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate(),
        )
        return when {
            minutes < 1 -> "Just now"
            minutes < 60 -> "$minutes min ago"
            days == 0L -> "${minutes / 60} h ago"
            days == 1L -> "Yesterday"
            days < 7 -> "$days days ago"
            else -> dayMonth(thenMs, zone)
        }
    }

    private fun dayMonth(ms: Long, zone: ZoneId) =
        DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH).format(Instant.ofEpochMilli(ms).atZone(zone))
}

/** Dates shown by Collaborate's recording list, for example "11/24/26, 2:05 PM" (month first, measured). */
object RecordingDates {
    private val FORMAT = DateTimeFormatter.ofPattern("M/d/yy, h:mm a", Locale.US)

    /** Epoch milliseconds, or null when the text has another format (then it is shown as is). */
    fun parse(text: String, zone: ZoneId = ZoneId.systemDefault()): Long? = runCatching {
        LocalDateTime.parse(text.trim().uppercase(Locale.US), FORMAT).atZone(zone).toInstant().toEpochMilli()
    }.getOrNull()
}
