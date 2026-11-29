package com.lectra.app.util

/** Turns untrusted display names (from Android's document picker) into safe file names. */
object FileNames {
    private const val MAX_BASE_LENGTH = 80
    private const val FALLBACK = "lecture"
    private val allowedPunctuation = setOf(' ', '-', '_', '(', ')')

    /**
     * Returns a base name (no extension) made only of letters, digits, spaces
     * and `-_()`. Path separators, control characters and dots are replaced,
     * so the result can never escape its directory or hide itself.
     */
    fun sanitizeBase(displayName: String): String {
        val withoutExtension = displayName.substringBeforeLast('.', displayName)
            .ifBlank { displayName }
        val cleaned = withoutExtension
            .map { c -> if (c.isLetterOrDigit() || c in allowedPunctuation) c else '_' }
            .joinToString("")
            .replace(Regex("\\s+"), " ")
            .replace(Regex("_+"), "_")
            .trim(' ', '_')
        return cleaned.take(MAX_BASE_LENGTH).trim(' ', '_').ifEmpty { FALLBACK }
    }

    /** Lower-case extension of an untrusted name ("Lecture.MP4" -> "mp4"), or "" when it is not plain letters and digits. */
    fun extension(displayName: String): String {
        val ext = displayName.substringAfterLast('.', "").lowercase()
        return if (ext.length in 1..5 && ext.all { it in 'a'..'z' || it in '0'..'9' }) ext else ""
    }
}
