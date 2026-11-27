package com.lectra.app.catalog

/**
 * When Courses reads Blackboard again (Phase 7.3). Pure Kotlin, unit-tested.
 *
 * Courses always shows the saved catalog first. Reading Blackboard pages is
 * slow (a hidden WebView loads Ultra, then Collaborate), so Lectra reads only
 * when the saved data is old enough to matter, never just because the tab was
 * opened again, and never while the phone is offline. A manual refresh always
 * reads. A failed read keeps the saved catalog and is not retried in a loop.
 */
object CatalogSync {
    /** The module list rarely changes during a term. */
    const val COURSES_MAX_AGE_MS = 6 * 60 * 60 * 1000L

    /** Recordings appear after each class: a module opened after this delay is read again. */
    const val MODULE_MAX_AGE_MS = 30 * 60 * 1000L

    /** After a failed or empty read, wait before trying again automatically. */
    const val RETRY_AFTER_MS = 5 * 60 * 1000L

    enum class Reason { NEVER_READ, STALE, FRESH, OFFLINE, RECENT_ATTEMPT }

    data class Decision(val read: Boolean, val reason: Reason)

    /** Automatic read of the module list when Courses is shown. */
    fun courses(refreshedAt: Long?, lastAttemptAt: Long?, now: Long, online: Boolean): Decision =
        decide(refreshedAt, lastAttemptAt, now, online, COURSES_MAX_AGE_MS)

    /** Automatic read of a module's recordings when the student opens it. */
    fun module(scannedAt: Long?, lastAttemptAt: Long?, now: Long, online: Boolean): Decision =
        decide(scannedAt, lastAttemptAt, now, online, MODULE_MAX_AGE_MS)

    private fun decide(readAt: Long?, lastAttemptAt: Long?, now: Long, online: Boolean, maxAge: Long): Decision {
        val fresh = readAt != null && now - readAt in 0 until maxAge
        return when {
            fresh -> Decision(false, Reason.FRESH)
            !online -> Decision(false, Reason.OFFLINE)
            lastAttemptAt != null && now - lastAttemptAt in 0 until RETRY_AFTER_MS -> Decision(false, Reason.RECENT_ATTEMPT)
            readAt == null -> Decision(true, Reason.NEVER_READ)
            else -> Decision(true, Reason.STALE)
        }
    }
}
