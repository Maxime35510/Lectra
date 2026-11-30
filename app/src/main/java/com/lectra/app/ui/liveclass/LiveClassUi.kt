package com.lectra.app.ui.liveclass

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardOptions
import com.lectra.app.R
import com.lectra.app.calendar.model.CalendarData
import com.lectra.app.calendar.model.CalendarEvent
import com.lectra.app.calendar.model.ClassUrl
import com.lectra.app.calendar.model.Delivery
import com.lectra.app.institution.Institution
import com.lectra.app.liveclass.ClassLinks
import com.lectra.app.liveclass.ClassPhase
import com.lectra.app.liveclass.CourseMatcher
import com.lectra.app.liveclass.JoinTarget
import com.lectra.app.liveclass.LiveClasses
import com.lectra.app.liveclass.LiveStatus
import com.lectra.app.liveclass.SessionObservation
import com.lectra.app.model.BlackboardCourse
import com.lectra.app.ui.components.ChipTone
import com.lectra.app.ui.components.HintText
import com.lectra.app.ui.components.StatusChip
import com.lectra.app.util.ModuleNames
import kotlinx.coroutines.delay
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** How the screens open a class: in Lectra (the institution's own pages, the student's session) or in the browser. */
data class JoinActions(
    val openInLectra: (String) -> Unit,
    val openExternal: (String) -> Unit,
)

/** The current time, refreshed every 30 seconds while shown (statuses and "in 12 min"). */
@Composable
fun rememberNow(): Instant {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            now = System.currentTimeMillis()
        }
    }
    return Instant.ofEpochMilli(now)
}

private val TIME = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)
private val DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)

/** "Today, 3:30 PM – 6:30 PM", "Tomorrow, 9:00 AM", "Wed 2 Dec, 12:00 PM" (the class's own time zone, named when not the phone's). */
fun whenText(event: CalendarEvent, now: Instant): String {
    val d = event.details
    val start = d.startsAt ?: return d.date.format(DAY)
    val today = now.atZone(d.zone).toLocalDate()
    val day = when (d.date) {
        today -> "Today"
        today.plusDays(1) -> "Tomorrow"
        else -> d.date.format(DAY)
    }
    val zone = if (d.zone == ZoneId.systemDefault()) "" else " (" + d.zone.id + ")"
    return "$day, " + start.toLocalTime().format(TIME) + (d.end?.let { " – " + it.format(TIME) } ?: "") + zone
}

/** "Starts in 25 min", "Scheduled now", or null. Timetable times only. */
fun countdown(event: CalendarEvent, now: Instant): String? {
    val start = event.details.startsAt?.toInstant() ?: return null
    return when (LiveClasses.phase(event, now)) {
        ClassPhase.UPCOMING -> {
            val minutes = Duration.between(now, start).toMinutes()
            when {
                minutes < 1 -> "Starts now"
                minutes < 60 -> "Starts in $minutes min"
                minutes < 24 * 60 -> "Starts in ${minutes / 60} h" + (if (minutes % 60 > 0) " ${minutes % 60} min" else "")
                else -> null
            }
        }
        ClassPhase.SCHEDULED_NOW -> "Scheduled now"
        else -> null
    }
}

@Composable
private fun StatusChips(status: LiveStatus?, countdown: String?) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        when (status) {
            LiveStatus.JOIN_OPEN -> StatusChip(status.label, ChipTone.SUCCESS)
            LiveStatus.ENDED -> StatusChip(status.label)
            LiveStatus.SCHEDULED -> StatusChip(status.label, ChipTone.INFO)
            null -> Unit
        }
        countdown?.let { StatusChip(it, ChipTone.ACCENT) }
    }
}

/**
 * "Next class" card (Home, Calendar, Courses): the class, its time and
 * place, what is verifiable about it, and Join class when there is
 * something real to join.
 */
@Composable
fun NextClassCard(
    event: CalendarEvent,
    data: CalendarData,
    institution: Institution,
    suggestion: CourseMatcher.Suggestion?,
    observation: SessionObservation?,
    now: Instant,
    actions: JoinActions,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    label: String = "Next class",
) {
    val d = event.details
    val courseId = data.courseIdFor(event) ?: suggestion?.course?.id
    val target = LiveClasses.joinTarget(event, data, institution, suggestion?.course?.id)
    val status = LiveClasses.status(event, courseId, observation, now)
    val scheme = MaterialTheme.colorScheme
    Card(onClick = onOpen, modifier = modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = scheme.surfaceContainerLow)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(label, style = MaterialTheme.typography.labelLarge, color = scheme.primary)
            Text(d.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(whenText(event, now), style = MaterialTheme.typography.bodyMedium)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Icon(painterResource(if (d.delivery == Delivery.ONLINE) R.drawable.ic_videocam else R.drawable.ic_place), null, Modifier.size(16.dp), tint = scheme.onSurfaceVariant)
                Text(
                    if (d.delivery == Delivery.ONLINE) "Online" + (d.location?.let { " · $it" } ?: "") else d.location ?: d.delivery.label,
                    style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            StatusChips(status, countdown(event, now))
            if (d.delivery == Delivery.ONLINE && target != JoinTarget.None) {
                JoinButtons(target, actions, compact = true)
            }
        }
    }
}

@Composable
private fun JoinButtons(target: JoinTarget, actions: JoinActions, compact: Boolean) {
    var confirmExternal by remember { mutableStateOf<String?>(null) }
    confirmExternal?.let { url -> ExternalLinkDialog(url, onOpen = { confirmExternal = null; actions.openExternal(url) }, onDismiss = { confirmExternal = null }) }
    when (target) {
        is JoinTarget.ClassLink -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { if (target.opensInLectra) actions.openInLectra(target.url) else confirmExternal = target.url }) {
                Icon(painterResource(R.drawable.ic_videocam), null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Join class")
            }
            if (target.opensInLectra && !compact) TextButton(onClick = { confirmExternal = target.url }) { Text("Open in browser") }
        }
        is JoinTarget.BlackboardCourse -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { actions.openInLectra(target.url) }) {
                Icon(painterResource(R.drawable.ic_videocam), null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Join class")
            }
            if (!compact) TextButton(onClick = { confirmExternal = target.url }) { Text("Open in browser") }
        }
        JoinTarget.None -> Unit
    }
}

@Composable
private fun ExternalLinkDialog(url: String, onOpen: () -> Unit, onDismiss: () -> Unit) {
    val host = runCatching { java.net.URI(url).host }.getOrNull() ?: url
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Open in your browser?") },
        text = {
            Text(
                "This opens $host in your browser. Your browser does not share Lectra's Blackboard session: sign in there if asked. " +
                    "Microphone and camera work in your browser, not inside Lectra.",
            )
        },
        confirmButton = { TextButton(onClick = onOpen) { Text("Open") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/**
 * The Join class part of a class's details: its Blackboard module (linked by
 * the student, or suggested from the module code), its class link, what is
 * verifiable about it, and the ways to join.
 */
@Composable
fun JoinClassSection(
    event: CalendarEvent,
    data: CalendarData,
    institution: Institution,
    courses: List<BlackboardCourse>,
    observation: SessionObservation?,
    actions: JoinActions,
    onLinkCourse: (BlackboardCourse?) -> Unit,
    onSetClassLink: (String?) -> String?,
) {
    val d = event.details
    val now = rememberNow()
    val linkedId = data.courseIdFor(event)
    val linkedName = data.moduleLink(d.moduleCode)?.courseName ?: courses.firstOrNull { it.id == linkedId }?.name
    val suggestion = if (linkedId == null) CourseMatcher.suggest(d.moduleCode, d.moduleName, courses) else null
    val classUrl = data.classUrlFor(event)
    val target = LiveClasses.joinTarget(event, data, institution, suggestion?.course?.id)
    val status = LiveClasses.status(event, linkedId ?: suggestion?.course?.id, observation, now)
    var pickCourse by rememberSaveable { mutableStateOf(false) }
    var editLink by rememberSaveable { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Join class", style = MaterialTheme.typography.titleSmall)
        if (LiveClasses.phase(event, now) != ClassPhase.PAST) StatusChips(status, countdown(event, now))

        // Blackboard module.
        LinkRow(
            label = "Blackboard module",
            value = when {
                linkedId != null -> ModuleNames.short(linkedName ?: "Linked course")
                suggestion != null -> ModuleNames.short(suggestion.course.name)
                courses.isEmpty() -> "Open Courses once to list your modules"
                else -> "Not linked"
            },
            detail = when {
                linkedId != null -> "Linked by you"
                suggestion != null -> "Suggested: " + suggestion.reason.label.lowercase()
                else -> null
            },
            action = if (courses.isEmpty()) null else if (suggestion != null) "Confirm" else if (linkedId != null) "Change" else "Link",
            onAction = { if (suggestion != null) onLinkCourse(suggestion.course) else pickCourse = true },
            secondary = if (suggestion != null) "Change" else null,
            onSecondary = { pickCourse = true },
        )

        // Class link.
        LinkRow(
            label = "Class link",
            value = classUrl?.let { runCatching { java.net.URI(it.url).host }.getOrNull() } ?: "None",
            detail = when (classUrl?.origin) {
                ClassUrl.Origin.ENTERED_BY_STUDENT -> "Added by you"
                ClassUrl.Origin.OFFICIAL -> "From Blackboard"
                null -> "Add the official link if your lecturer gave one"
            },
            action = if (classUrl == null) "Add" else "Edit",
            onAction = { editLink = true },
        )

        if (d.delivery == Delivery.ONLINE || classUrl != null) {
            when (target) {
                JoinTarget.None -> HintText("Link this class to its Blackboard module, or add its class link, to join it from Lectra.")
                is JoinTarget.BlackboardCourse -> HintText(
                    "Opens the module on Blackboard in Lectra, signed in as you: use Collaborate's Join session there. " +
                        "In Lectra you can watch, listen and chat; for your microphone or camera, open it in your browser.",
                )
                is JoinTarget.ClassLink -> HintText(
                    if (target.opensInLectra) "Opens in Lectra with your Blackboard session (watch, listen and chat; microphone and camera in your browser)."
                    else "Opens in your browser.",
                )
            }
            JoinButtons(target, actions, compact = false)
        } else if (target is JoinTarget.BlackboardCourse) {
            TextButton(onClick = { actions.openInLectra(target.url) }) { Text("Open module on Blackboard") }
        }
    }

    if (pickCourse) {
        CoursePickerDialog(
            courses = courses,
            selected = linkedId ?: suggestion?.course?.id,
            moduleCode = d.moduleCode,
            onPick = { pickCourse = false; onLinkCourse(it) },
            onDismiss = { pickCourse = false },
        )
    }
    if (editLink) {
        ClassLinkDialog(
            initial = classUrl?.url.orEmpty(),
            moduleCode = d.moduleCode,
            canRemove = classUrl != null,
            onSave = { input -> onSetClassLink(input).also { if (it == null) editLink = false } },
            onDismiss = { editLink = false },
        )
    }
}

@Composable
private fun LinkRow(
    label: String,
    value: String,
    detail: String?,
    action: String?,
    onAction: () -> Unit,
    secondary: String? = null,
    onSecondary: () -> Unit = {},
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            detail?.let { HintText(it) }
        }
        secondary?.let { TextButton(onClick = onSecondary) { Text(it) } }
        action?.let { TextButton(onClick = onAction) { Text(it) } }
    }
}

@Composable
private fun CoursePickerDialog(courses: List<BlackboardCourse>, selected: String?, moduleCode: String?, onPick: (BlackboardCourse?) -> Unit, onDismiss: () -> Unit) {
    var choice by remember { mutableStateOf(selected) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Blackboard module") },
        text = {
            Column {
                Text(
                    (moduleCode?.let { "Every class of $it is linked. " } ?: "") + "Only your own courses are listed.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(courses, key = { it.id }) { c ->
                        Row(
                            Modifier.fillMaxWidth().clickable { choice = c.id }.padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = choice == c.id, onClick = { choice = c.id })
                            Column {
                                Text(ModuleNames.short(c.name), style = MaterialTheme.typography.bodyMedium)
                                Text(c.name, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onPick(courses.firstOrNull { it.id == choice }) }, enabled = choice != null) { Text("Link") } },
        dismissButton = {
            Row {
                if (selected != null) TextButton(onClick = { onPick(null) }) { Text("Unlink") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}

@Composable
private fun ClassLinkDialog(initial: String, moduleCode: String?, canRemove: Boolean, onSave: (String?) -> String?, onDismiss: () -> Unit) {
    var text by rememberSaveable { mutableStateOf(initial) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Class link") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Paste the official link of the class, as your institution or lecturer gave it (https only)." +
                        (moduleCode?.let { " It is used for every class of $it." } ?: ""),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.take(ClassLinks.MAX_LENGTH + 1); error = null },
                    singleLine = true,
                    isError = error != null,
                    supportingText = error?.let { { Text(it) } },
                    placeholder = { Text("https://") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = { TextButton(onClick = { error = onSave(text) }) { Text("Save") } },
        dismissButton = {
            Row {
                if (canRemove) TextButton(onClick = { onSave(null) }) { Text("Remove") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}

/** One line for a Courses module card: "Next class: Tomorrow, 9:00 AM · Online". */
fun nextClassLine(event: CalendarEvent, now: Instant): String =
    "Next class: " + whenText(event, now) + if (event.details.delivery == Delivery.ONLINE) " · Online" else ""
