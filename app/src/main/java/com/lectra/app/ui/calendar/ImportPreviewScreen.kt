package com.lectra.app.ui.calendar

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.lectra.app.R
import com.lectra.app.calendar.importing.ImportPlan
import com.lectra.app.calendar.model.CalendarEvent
import com.lectra.app.calendar.model.Confidence
import com.lectra.app.calendar.model.Corrections
import com.lectra.app.calendar.model.DayNoteKind
import com.lectra.app.calendar.model.Delivery
import com.lectra.app.calendar.model.EventKind
import com.lectra.app.calendar.parse.IssueLevel
import com.lectra.app.calendar.parse.ParsedEvent
import com.lectra.app.ui.components.ChipTone
import com.lectra.app.ui.components.HintText
import com.lectra.app.ui.components.SectionCard
import com.lectra.app.ui.components.SectionHeader
import com.lectra.app.ui.components.StatusChip
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Preview of an import: what was read, what will change, what needs a check.
 * Nothing is stored before Import (or Apply changes) is tapped.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImportPreviewScreen(
    plan: ImportPlan,
    onCorrect: (String, Corrections) -> Unit,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    BackHandler(onBack = onCancel)
    var editKey by rememberSaveable { mutableStateOf<String?>(null) }
    val parsed = plan.parsed
    val lectures = parsed.events.filter { it.details.kind == EventKind.LECTURE }
    val others = parsed.events.filter { !it.details.kind.isModuleClass }
    val otherClasses = parsed.events.size - lectures.size - others.size
    val daysOff = parsed.notes.filter { it.kind != DayNoteKind.KEY_DATE }.map { it.date }.distinct().size

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Import timetable") },
                navigationIcon = { IconButton(onClick = onCancel) { Icon(painterResource(R.drawable.ic_close), contentDescription = "Cancel import") } },
            )
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Row(
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedButton(onClick = onCancel) { Text("Cancel") }
                    Button(onClick = onConfirm, enabled = parsed.events.isNotEmpty(), modifier = Modifier.weight(1f)) {
                        Text(
                            maxLines = 1,
                            text =
                            when {
                                plan.upToDate -> "Done"
                                plan.isFirstImport -> "Import ${plan.added.size} classes"
                                else -> "Apply changes"
                            },
                        )
                    }
                }
            }
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                SectionCard(title = "Detected", icon = R.drawable.ic_calendar) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(plan.document.fileName, style = MaterialTheme.typography.bodyMedium)
                        parsed.title?.let { HintText(it) }
                        parsed.publishedOn?.let { HintText("Last updated " + it.format(LONG_DATE)) }
                        val start = parsed.coverageStart
                        val end = parsed.coverageEnd
                        if (start != null && end != null) {
                            HintText(start.format(DAY_MONTH_YEAR) + " – " + end.format(DAY_MONTH_YEAR) + " · ${parsed.weeks} weeks")
                        }
                        HintText(if (parsed.zoneAssumed) "Times read in this phone's time zone (${parsed.zone.id})" else "Times in ${parsed.zone.id}")
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Count("${lectures.size} lectures", "${lectures.count { it.details.delivery == Delivery.IN_PERSON }} in person · ${lectures.count { it.details.delivery == Delivery.ONLINE }} online")
                        lectures.groupBy { it.details.moduleCode }.forEach { (code, list) ->
                            HintText("${list.first().details.moduleName ?: code ?: "Other"}: ${list.size}")
                        }
                        if (otherClasses > 0) Count("$otherClasses other classes", null)
                        if (others.isNotEmpty()) Count("${others.size} workshops and student activities", "Shown separately from lectures")
                        if (daysOff > 0) Count("$daysOff days without classes", "Holidays, breaks and assessment days")
                    }
                }
            }
            if (!plan.isFirstImport) {
                item {
                    SectionCard(title = "Changes") {
                        if (plan.upToDate) {
                            Text("Your calendar already matches this timetable.", style = MaterialTheme.typography.bodyMedium)
                        }
                        plan.sameFileAs?.let { HintText("You imported this exact file before.") }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            StatusChip("${plan.added.size} new", if (plan.added.isEmpty()) ChipTone.NEUTRAL else ChipTone.INFO)
                            StatusChip("${plan.changed.size} changed", if (plan.changed.isEmpty()) ChipTone.NEUTRAL else ChipTone.INFO)
                            StatusChip("${plan.removed.size} removed", if (plan.removed.isEmpty()) ChipTone.NEUTRAL else ChipTone.ERROR)
                            StatusChip("${plan.unchanged.size} unchanged")
                        }
                        if (plan.kept.isNotEmpty()) HintText("${plan.kept.size} classes are not in this file. ${plan.keptReason.orEmpty()}")
                    }
                }
            }
            val notices = parsed.issues.filter { it.level != IssueLevel.INFO } + parsed.issues.filter { it.level == IssueLevel.INFO }
            if (notices.isNotEmpty()) {
                item {
                    SectionCard(title = "To know") {
                        notices.forEach { issue ->
                            HintText(
                                (issue.date?.let { it.format(DAY_MONTH_YEAR) + ": " } ?: "") + issue.message,
                                if (issue.level == IssueLevel.INFO) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            }
            if (plan.removed.isNotEmpty()) {
                item { SectionHeader("Removed from the timetable") }
                items(plan.removed, key = { "removed-" + it.id }) { StoredRow(it) }
            }
            if (plan.changed.isNotEmpty()) {
                item { SectionHeader("Changed") }
                items(plan.changed, key = { "changed-" + it.before.id }) { change ->
                    PreviewRow(change.after, plan.corrections[change.after.key], "Changed: " + change.fields.joinToString { it.label.lowercase() }) { editKey = change.after.key }
                }
            }
            if (plan.added.isNotEmpty()) {
                item { SectionHeader(if (plan.isFirstImport) "Classes" else "New") }
                items(plan.added, key = { "added-" + it.key }) { event ->
                    PreviewRow(event, plan.corrections[event.key], null) { editKey = event.key }
                }
            }
            item { HintText("Tap a class to correct it before importing. Nothing is saved until you confirm.") }
        }
    }

    val editing = editKey?.let { key -> plan.parsed.events.firstOrNull { it.key == key } }
    if (editing != null) {
        EditEventDialog(
            source = editing.details,
            corrections = plan.corrections[editing.key] ?: Corrections.NONE,
            uncertain = uncertain(editing),
            onDismiss = { editKey = null },
            onSave = { correction ->
                onCorrect(editing.key, correction)
                editKey = null
            },
        )
    }
}

private val LONG_DATE = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH)

private fun uncertain(event: ParsedEvent) = event.confidence.filterValues { it == Confidence.LOW || it == Confidence.MISSING }.keys

@Composable
private fun Count(title: String, detail: String?) {
    Column {
        Text(title, style = MaterialTheme.typography.bodyMedium)
        detail?.let { HintText(it) }
    }
}

@Composable
private fun PreviewRow(event: ParsedEvent, correction: Corrections?, note: String?, onClick: () -> Unit) {
    val stored = CalendarEvent(
        id = event.key,
        key = event.key,
        series = "",
        source = event.details,
        confidence = event.confidence,
        corrections = correction ?: Corrections.NONE,
        page = event.page,
        firstRevision = "",
        lastChangedRevision = "",
    )
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        HintText(event.details.date.format(DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.ENGLISH)) + (note?.let { " · $it" } ?: ""))
        EventCard(stored, onClick = onClick)
    }
}

@Composable
private fun StoredRow(event: CalendarEvent) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        HintText(event.details.date.format(DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.ENGLISH)) + " · will be removed")
        EventCard(event, onClick = {})
    }
}
