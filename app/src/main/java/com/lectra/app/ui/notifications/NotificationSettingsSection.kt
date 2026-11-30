package com.lectra.app.ui.notifications

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.lectra.app.notifications.ClassReminders
import com.lectra.app.notifications.NotificationCategory
import com.lectra.app.notifications.NotificationFeatures
import com.lectra.app.notifications.NotificationSettings
import com.lectra.app.notifications.NotificationSettingsStore
import com.lectra.app.notifications.ReminderDelays
import com.lectra.app.ui.components.ComingSoonBadge
import com.lectra.app.ui.components.HintText
import com.lectra.app.ui.components.SwitchRow
import kotlinx.coroutines.launch

/**
 * Settings › Notifications: one switch per category (with how Lectra learns
 * about it), the reminder delays and the reminders' sound. Every change plans
 * the reminders again.
 */
@Composable
fun NotificationSettingsSection(notificationsAllowed: Boolean, onAllowNotifications: () -> Unit) {
    val context = LocalContext.current
    val store = remember { NotificationSettingsStore(context) }
    val settings by store.settings.collectAsState(initial = NotificationSettings())
    val scope = rememberCoroutineScope()
    fun change(block: suspend () -> Unit) = scope.launch {
        block()
        ClassReminders.reschedule(context)
    }

    if (!notificationsAllowed) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            HintText("Android notifications are off for Lectra. Notifications are still listed in Home's bell.", MaterialTheme.colorScheme.error)
            androidx.compose.material3.TextButton(onClick = onAllowNotifications) { Text("Allow notifications") }
        }
        HorizontalDivider(Modifier.padding(start = 16.dp))
    }
    NotificationCategory.entries.forEachIndexed { index, category ->
        if (index > 0) HorizontalDivider(Modifier.padding(start = 16.dp))
        val available = NotificationFeatures.isAvailable(category)
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(category.label, style = MaterialTheme.typography.bodyLarge)
                HintText(if (available) category.detection else NotificationFeatures.unavailableReason(category))
            }
            if (available) {
                Switch(checked = settings.isOn(category), onCheckedChange = { on -> change { store.setEnabled(category, on) } })
            } else {
                ComingSoonBadge()
            }
        }
        if (category == NotificationCategory.UPCOMING_CLASS && settings.isOn(category)) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Remind me before a class", style = MaterialTheme.typography.bodyMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ReminderDelays.CHOICES.forEach { minutes ->
                        val selected = minutes in settings.reminderDelays
                        FilterChip(
                            selected = selected,
                            // At most three reminders per class.
                            enabled = selected || settings.reminderDelays.size < ReminderDelays.MAX,
                            onClick = {
                                val next = if (selected) settings.reminderDelays - minutes else settings.reminderDelays + minutes
                                change { store.setReminderDelays(next) }
                            },
                            label = { Text(ReminderDelays.label(minutes)) },
                        )
                    }
                }
                if (settings.reminderDelays.isEmpty()) HintText("No reminder time chosen: no class reminder is shown.")
            }
            SwitchRow("Sound for class reminders", "Off: reminders are silent, like every Lectra notification.", settings.reminderSound) { on ->
                change { store.setReminderSound(on) }
            }
        }
    }
}
