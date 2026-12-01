package com.lectra.app.liveclass

import android.content.Context
import com.lectra.app.institution.Institution
import com.lectra.app.notifications.NotificationCategory
import com.lectra.app.notifications.NotificationKeys
import com.lectra.app.notifications.NotificationRequest
import com.lectra.app.notifications.Notifier
import com.lectra.app.notifications.TargetKind
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Tells the rest of Lectra that a calendar changed (reminders are planned again). */
object CalendarChanges {
    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version.asStateFlow()

    fun notifyChanged() = _version.update { it + 1 }

    /**
     * A newer timetable the student imported changed classes: recorded in the
     * Notification Center (the student is in Lectra, so no Android alert).
     */
    suspend fun timetableChanged(context: Context, active: Institution?, account: String?, revisionId: String, added: Int, changed: Int, removed: Int) {
        val parts = listOfNotNull(
            added.takeIf { it > 0 }?.let { "$it new" },
            changed.takeIf { it > 0 }?.let { "$it changed" },
            removed.takeIf { it > 0 }?.let { "$it removed" },
        )
        Notifier.post(
            context,
            NotificationRequest(
                key = NotificationKeys.of("timetable", active?.id, account, revisionId),
                category = NotificationCategory.TIMETABLE_CHANGED,
                title = "Timetable updated",
                text = parts.joinToString(", ") + " " + if (added + changed + removed == 1) "class" else "classes",
                institutionId = active?.id,
                account = account,
                target = TargetKind.CALENDAR_EVENT,
            ),
            show = false,
        )
    }
}
