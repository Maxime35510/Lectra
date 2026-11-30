package com.lectra.app.ui.notifications

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.lectra.app.R
import com.lectra.app.notifications.NotificationCategory
import com.lectra.app.notifications.NotificationEntry
import com.lectra.app.ui.components.EmptyState
import com.lectra.app.ui.components.HintText
import com.lectra.app.util.RelativeTime

/**
 * The Notification Center, reached from Home's bell: what Lectra notified
 * (or recorded quietly while the student was in the app), newest first,
 * kept on the phone for 60 days. Not a sixth tab.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationCenterScreen(
    entries: List<NotificationEntry>,
    notificationsAllowed: Boolean,
    onOpen: (NotificationEntry) -> Unit,
    onMarkAllRead: () -> Unit,
    onClear: () -> Unit,
    onAllowNotifications: () -> Unit,
    onSettings: () -> Unit,
    onClose: () -> Unit,
) {
    BackHandler(onBack = onClose)
    var menu by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Notifications") },
                navigationIcon = { IconButton(onClick = onClose) { Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "Back") } },
                actions = {
                    if (entries.any { !it.read }) TextButton(onClick = onMarkAllRead) { Text("Mark all read") }
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(painterResource(R.drawable.ic_more_vert), contentDescription = "More") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text("Notification settings") }, onClick = { menu = false; onSettings() })
                            if (entries.isNotEmpty()) DropdownMenuItem(text = { Text("Clear all") }, onClick = { menu = false; confirmClear = true })
                        }
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 24.dp)) {
            if (!notificationsAllowed) {
                item {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        HintText("Android notifications are off for Lectra: reminders are only listed here.")
                        TextButton(onClick = onAllowNotifications) { Text("Allow notifications") }
                    }
                }
            }
            if (entries.isEmpty()) {
                item {
                    EmptyState(
                        "No notifications",
                        "Class reminders, new recordings, finished processing and timetable changes appear here.",
                        Modifier.padding(top = 48.dp),
                    )
                }
            }
            items(entries, key = { it.id }) { entry ->
                EntryRow(entry, onClick = { onOpen(entry) })
                HorizontalDivider(Modifier.padding(start = 56.dp))
            }
        }
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear all notifications?") },
            text = { Text("The list is emptied. Nothing already notified comes back.") },
            confirmButton = { TextButton(onClick = { confirmClear = false; onClear() }) { Text("Clear") } },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun EntryRow(entry: NotificationEntry, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
            Icon(painterResource(icon(entry.category)), null, tint = if (entry.read) scheme.onSurfaceVariant else scheme.primary, modifier = Modifier.size(22.dp))
        }
        Column(Modifier.weight(1f).padding(start = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    entry.title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (entry.read) FontWeight.Normal else FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                if (!entry.read) Box(Modifier.size(8.dp).background(scheme.primary, CircleShape))
            }
            Text(entry.text, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
            Text(
                entry.category.label + " · " + RelativeTime.format(entry.createdAt, System.currentTimeMillis()),
                style = MaterialTheme.typography.labelSmall,
                color = scheme.onSurfaceVariant,
            )
        }
    }
}

private fun icon(category: NotificationCategory): Int = when (category) {
    NotificationCategory.UPCOMING_CLASS -> R.drawable.ic_schedule
    NotificationCategory.CLASS_AVAILABLE -> R.drawable.ic_videocam
    NotificationCategory.NEW_RECORDING -> R.drawable.ic_school
    NotificationCategory.PROCESSING_COMPLETED -> R.drawable.ic_check_circle
    NotificationCategory.PROCESSING_FAILED -> R.drawable.ic_error
    NotificationCategory.NEW_ANNOUNCEMENT -> R.drawable.ic_notifications
    NotificationCategory.TIMETABLE_CHANGED -> R.drawable.ic_calendar
}
