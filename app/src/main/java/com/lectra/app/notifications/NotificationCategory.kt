package com.lectra.app.notifications

/**
 * The kinds of notification Lectra can show, each switchable in Settings ›
 * Notifications and each with its own Android notification channel (so the
 * student can also tune them in Android's settings). Processing results keep
 * the existing channels of [com.lectra.app.work.ProcessingNotifications].
 *
 * [detection] says honestly how Lectra learns about the event; nothing is
 * promised as instant when it is not.
 */
enum class NotificationCategory(
    val label: String,
    val detection: String,
    val channelId: String?,
    val channelName: String,
    val defaultOn: Boolean,
) {
    UPCOMING_CLASS(
        "Upcoming class",
        "Before each class of your timetable, at the times you choose below. Android may deliver it a few minutes late when the phone is idle.",
        "class_reminders", "Class reminders", true,
    ),
    CLASS_AVAILABLE(
        "Online class available",
        "When Collaborate shows that an online class can be joined. Checked once around the start of each online class linked to a Blackboard module, while you are signed in.",
        "online_classes", "Online classes", true,
    ),
    NEW_RECORDING(
        "New recording available",
        "When Lectra sees a new recording in a module: when Courses reads it, and in a check after each linked class. Blackboard may publish recordings hours later.",
        "new_recordings", "New recordings", true,
    ),
    PROCESSING_COMPLETED("Processing completed", "When a download, transcription or upload finishes.", null, "Results", true),
    PROCESSING_FAILED("Processing failed", "When a job fails, is interrupted or needs you.", null, "Results", true),
    NEW_ANNOUNCEMENT(
        "New Blackboard announcement",
        "When Lectra reads your course announcements on Blackboard.",
        "announcements", "Announcements", true,
    ),
    TIMETABLE_CHANGED(
        "Timetable changes",
        "When a newer timetable you import changes, adds or removes classes.",
        "timetable", "Timetable changes", true,
    ),
    ;

    companion object {
        fun byName(name: String?): NotificationCategory? = entries.firstOrNull { it.name == name }
    }
}

/** Reminder delays the student can choose, in minutes before a class. */
object ReminderDelays {
    val CHOICES = listOf(5, 10, 15, 30, 60)
    val DEFAULT = setOf(15)

    /** At most three reminders per class. */
    const val MAX = 3

    fun valid(delays: Set<Int>): Set<Int> = delays.filter { it in CHOICES }.sorted().take(MAX).toSet()

    fun label(minutes: Int): String = if (minutes >= 60 && minutes % 60 == 0) "${minutes / 60} h" else "$minutes min"
}

/** The student's notification choices (Settings › Notifications). */
data class NotificationSettings(
    val disabled: Set<NotificationCategory> = emptySet(),
    val reminderDelays: Set<Int> = ReminderDelays.DEFAULT,
    /** Class reminders make a sound. Off by default, like every Lectra notification. */
    val reminderSound: Boolean = false,
) {
    fun isOn(category: NotificationCategory): Boolean = category !in disabled
}
