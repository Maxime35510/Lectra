package com.lectra.app.notifications

/**
 * Which categories Lectra can really detect today. A category without a
 * reliable mechanism is shown as Coming soon in Settings and never promised.
 */
object NotificationFeatures {
    /**
     * Not yet: PSB's online classes go through Collaborate's course room, and
     * the session menu could not be observed during a real online class
     * (docs/PHASE_V1.md §5).
     */
    private const val COLLABORATE_SESSIONS = false

    /** Not yet: no announcement exists on the owner's courses to observe (docs/PHASE_V1.md §5). */
    private const val ANNOUNCEMENTS = false

    fun isAvailable(category: NotificationCategory): Boolean = when (category) {
        NotificationCategory.CLASS_AVAILABLE -> COLLABORATE_SESSIONS
        NotificationCategory.NEW_ANNOUNCEMENT -> ANNOUNCEMENTS
        else -> true
    }

    fun unavailableReason(category: NotificationCategory): String = when (category) {
        NotificationCategory.CLASS_AVAILABLE -> "Lectra cannot yet read reliably when Collaborate opens a session. Use Join class at the class's time."
        NotificationCategory.NEW_ANNOUNCEMENT -> "Lectra cannot yet read Blackboard announcements reliably."
        else -> ""
    }
}
