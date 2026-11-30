package com.lectra.app.notifications

/**
 * Which categories Lectra can really detect today. A category without a
 * reliable mechanism is shown as Coming soon in Settings and never promised.
 */
object NotificationFeatures {
    /** Set when the Collaborate session check is available (docs/PHASE_V1.md). */
    @Volatile
    var collaborateSessions: Boolean = false

    /** Set when the announcement reader is available (docs/PHASE_V1.md). */
    @Volatile
    var announcements: Boolean = false

    fun isAvailable(category: NotificationCategory): Boolean = when (category) {
        NotificationCategory.CLASS_AVAILABLE -> collaborateSessions
        NotificationCategory.NEW_ANNOUNCEMENT -> announcements
        else -> true
    }

    fun unavailableReason(category: NotificationCategory): String = when (category) {
        NotificationCategory.CLASS_AVAILABLE -> "Lectra cannot yet read reliably when Collaborate opens a session. Use Join class at the class's time."
        NotificationCategory.NEW_ANNOUNCEMENT -> "Lectra cannot yet read Blackboard announcements reliably."
        else -> ""
    }
}
