package com.lectra.app.notifications

import com.lectra.app.calendar.model.CalendarData
import com.lectra.app.calendar.model.CalendarEvent
import com.lectra.app.calendar.model.Delivery
import com.lectra.app.calendar.model.EventDetails
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One class reminder to schedule. */
data class PlannedReminder(
    /** Stable key: event, its start instant and the delay. A moved class gets a new key. */
    val key: String,
    val institutionId: String,
    val owner: String,
    val eventId: String,
    val startsAt: Instant,
    val delayMinutes: Int,
    val fireAt: Instant,
)

/**
 * Which class reminders to schedule (pure, unit-tested). Only the next
 * [HORIZON] is scheduled; a daily planning job and every calendar change
 * plan again, so the queue of pending jobs stays small. A reminder whose
 * time has already passed while its class has not started is kept (it is
 * shown at once), but only the latest such one per class.
 */
object ReminderPlanner {
    val HORIZON: Duration = Duration.ofHours(48)

    fun plan(data: CalendarData, delays: Set<Int>, now: Instant, horizon: Duration = HORIZON): List<PlannedReminder> {
        if (delays.isEmpty()) return emptyList()
        val until = now.plus(horizon)
        return data.activeEvents.flatMap { event ->
            val start = event.details.startsAt?.toInstant() ?: return@flatMap emptyList()
            if (!start.isAfter(now) || start.isAfter(until)) return@flatMap emptyList()
            val all = delays.sortedDescending().map { delay ->
                PlannedReminder(
                    key = key(data.institutionId, data.owner, event.id, start.epochSecond, delay),
                    institutionId = data.institutionId,
                    owner = data.owner,
                    eventId = event.id,
                    startsAt = start,
                    delayMinutes = delay,
                    fireAt = start.minus(Duration.ofMinutes(delay.toLong())),
                )
            }
            val (overdue, future) = all.partition { !it.fireAt.isAfter(now) }
            future + listOfNotNull(overdue.minByOrNull { it.delayMinutes })
        }.sortedBy { it.fireAt }
    }

    /**
     * Whether a reminder that fires now is still worth showing: the class
     * still exists at the same time and has not started. Android may run the
     * job late; a reminder after the start is dropped.
     */
    fun stillValid(reminder: PlannedReminderRef, event: CalendarEvent?, now: Instant, owner: String, settings: NotificationSettings): Boolean {
        if (reminder.owner != owner || !settings.isOn(NotificationCategory.UPCOMING_CLASS) || reminder.delayMinutes !in settings.reminderDelays) return false
        if (event == null) return false
        val start = event.details.startsAt?.toInstant() ?: return false
        return start.epochSecond == reminder.startEpochSecond && now.isBefore(start) &&
            !now.isBefore(start.minus(Duration.ofMinutes(reminder.delayMinutes.toLong()))) &&
            reminder.key == key(reminder.institutionId, owner, event.id, start.epochSecond, reminder.delayMinutes)
    }

    fun wasDelivered(log: NotificationLog, reminder: PlannedReminder): Boolean {
        if (log.wasDelivered(reminder.key)) return true
        val oldKey = NotificationKeys.of("reminder", reminder.institutionId, reminder.eventId, reminder.startsAt.epochSecond, reminder.delayMinutes)
        return log.entries.any { it.id == oldKey && it.institutionId == reminder.institutionId &&
            (it.account ?: "local") == reminder.owner }
    }

    private fun key(institutionId: String, owner: String, eventId: String, startsAt: Long, delay: Int) =
        NotificationKeys.of("reminder", institutionId, owner, eventId, startsAt, delay)

    private val TIME = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)

    /** "Starts at 3:30 PM (in 15 min) · Online" — times in the class's own zone, labelled when not the phone's. */
    fun text(details: EventDetails, now: Instant, phoneZone: ZoneId = ZoneId.systemDefault()): String {
        val start = details.startsAt ?: return details.title
        val minutes = Duration.between(now, start.toInstant()).toMinutes().coerceAtLeast(0)
        val left = when {
            minutes < 1 -> "now"
            minutes < 60 -> "in $minutes min"
            minutes % 60 == 0L -> "in ${minutes / 60} h"
            else -> "in ${minutes / 60} h ${minutes % 60} min"
        }
        val zone = if (details.zone == phoneZone) "" else " " + details.zone.id
        val place = when (details.delivery) {
            Delivery.ONLINE -> "Online"
            else -> details.location ?: details.delivery.label
        }
        return "Starts at ${start.toLocalTime().format(TIME)}$zone ($left) · $place"
    }

    fun title(details: EventDetails): String =
        listOfNotNull(details.title, details.sessionNumber?.let { "${details.kind.label} $it" }).joinToString(" · ")
}

/** What a reminder job carries (no content: IDs and times only). */
data class PlannedReminderRef(val key: String, val institutionId: String, val owner: String, val eventId: String, val startEpochSecond: Long, val delayMinutes: Int)

internal fun PlannedReminder.ref() = PlannedReminderRef(key, institutionId, owner, eventId, startsAt.epochSecond, delayMinutes)
