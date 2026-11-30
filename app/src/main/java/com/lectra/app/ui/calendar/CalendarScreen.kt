package com.lectra.app.ui.calendar

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.launch
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lectra.app.R
import com.lectra.app.calendar.model.CalendarData
import com.lectra.app.calendar.model.CalendarEvent
import com.lectra.app.calendar.model.Corrections
import com.lectra.app.calendar.model.DayNote
import com.lectra.app.calendar.model.DayNoteKind
import com.lectra.app.calendar.model.Delivery
import com.lectra.app.calendar.model.EventDetails
import com.lectra.app.calendar.model.EventField
import com.lectra.app.ui.components.ChipTone
import com.lectra.app.ui.components.ComingSoonBadge
import com.lectra.app.ui.components.EmptyState
import com.lectra.app.ui.components.HintText
import com.lectra.app.ui.components.StatusChip
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/** MIME types offered by the file picker; files are still checked from their bytes. */
internal val TIMETABLE_TYPES = arrayOf("application/pdf")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CalendarScreen(
    viewModel: CalendarViewModel,
    institution: com.lectra.app.institution.Institution,
    courses: List<com.lectra.app.model.BlackboardCourse>,
    observations: Map<String, com.lectra.app.liveclass.SessionObservation>,
    joinActions: com.lectra.app.ui.liveclass.JoinActions,
    /** A class to show (from a notification), consumed once shown. */
    openEventId: String? = null,
    onEventOpened: () -> Unit = {},
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) viewModel.importDocument(uri) }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            viewModel.dismissMessage()
        }
    }
    var menuOpen by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }
    var detailsFor by rememberSaveable { mutableStateOf<String?>(null) }
    var editFor by rememberSaveable { mutableStateOf<String?>(null) }
    val data = state.data
    LaunchedEffect(openEventId, data) {
        val target = openEventId ?: return@LaunchedEffect
        val event = data?.events?.firstOrNull { it.id == target } ?: return@LaunchedEffect
        viewModel.select(event.details.date)
        detailsFor = event.id
        onEventOpened()
    }
    val now = com.lectra.app.ui.liveclass.rememberNow()
    val failed = state.import as? ImportState.Failed

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Calendar") },
                actions = {
                    if (data != null && data.activeEvents.isNotEmpty()) {
                        // Today is always offered: it jumps back to the current month and selects today.
                        TextButton(onClick = viewModel::today, enabled = state.selected != LocalDate.now() || state.month != YearMonth.now()) { Text("Today") }
                        IconButton(onClick = { picker.launch(TIMETABLE_TYPES) }) {
                            Icon(painterResource(R.drawable.ic_upload_file), contentDescription = "Import timetable")
                        }
                        Box {
                            IconButton(onClick = { menuOpen = true }) { Icon(painterResource(R.drawable.ic_more_vert), contentDescription = "More") }
                            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                DropdownMenuItem(text = { Text("Remove timetable") }, onClick = { menuOpen = false; confirmRemove = true })
                            }
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        when {
            data == null -> Box(Modifier.fillMaxSize().padding(padding))
            data.activeEvents.isEmpty() && data.notes.isEmpty() -> NoTimetable(
                reading = state.import is ImportState.Reading,
                onImport = { picker.launch(TIMETABLE_TYPES) },
                modifier = Modifier.padding(padding),
            )
            else -> CalendarContent(
                data = data,
                month = state.month,
                selected = state.selected,
                reading = state.import is ImportState.Reading,
                onSelect = viewModel::select,
                onMonth = viewModel::showMonth,
                onOpen = { detailsFor = it.id },
                padding = padding,
                header = com.lectra.app.liveclass.LiveClasses.nextClass(data, now)?.let { next ->
                    {
                        com.lectra.app.ui.liveclass.NextClassCard(
                            event = next,
                            data = data,
                            institution = institution,
                            suggestion = com.lectra.app.liveclass.CourseMatcher.suggest(next.details.moduleCode, next.details.moduleName, courses)
                                .takeIf { data.courseIdFor(next) == null },
                            observation = data.courseIdFor(next)?.let(observations::get),
                            now = now,
                            actions = joinActions,
                            onOpen = { viewModel.select(next.details.date); detailsFor = next.id },
                        )
                    }
                },
            )
        }
    }

    if (failed != null) {
        AlertDialog(
            onDismissRequest = viewModel::cancelImport,
            title = { Text("Timetable not imported") },
            text = { Text(failed.message) },
            confirmButton = { TextButton(onClick = viewModel::cancelImport) { Text("OK") } },
        )
    }
    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text("Remove timetable?") },
            text = { Text("All classes, your corrections and the import history are removed from this phone for this account. Your timetable file is not touched.") },
            confirmButton = { TextButton(onClick = { confirmRemove = false; viewModel.removeTimetable() }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text("Cancel") } },
        )
    }
    val detailsEvent = detailsFor?.let { id -> data?.events?.firstOrNull { it.id == id } }
    if (detailsEvent != null && data != null) {
        ModalBottomSheet(onDismissRequest = { detailsFor = null }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            EventDetailsSheet(detailsEvent, data, onEdit = { editFor = detailsEvent.id }) {
                com.lectra.app.ui.liveclass.JoinClassSection(
                    event = detailsEvent,
                    data = data,
                    institution = institution,
                    courses = courses,
                    observation = data.courseIdFor(detailsEvent)?.let(observations::get),
                    actions = joinActions,
                    onLinkCourse = { course -> viewModel.linkCourse(detailsEvent, course?.id, course?.name) },
                    onSetClassLink = { input -> viewModel.setClassLink(detailsEvent, input) },
                )
            }
        }
    }
    val editEvent = editFor?.let { id -> data?.events?.firstOrNull { it.id == id } }
    if (editEvent != null) {
        EditEventDialog(
            source = editEvent.source,
            corrections = editEvent.corrections,
            uncertain = editEvent.uncertainFields,
            onDismiss = { editFor = null },
            onSave = { correction ->
                viewModel.correctEvent(editEvent.id, correction)
                editFor = null
            },
        )
    }
}

@Composable
private fun NoTimetable(reading: Boolean, onImport: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(painterResource(R.drawable.ic_calendar), null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(48.dp))
        EmptyState("No timetable yet", "Import your timetable PDF to see your classes by day and month, also offline.")
        Button(onClick = onImport, enabled = !reading) {
            Icon(painterResource(R.drawable.ic_upload_file), null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(if (reading) "Reading…" else "Import timetable")
        }
        HintText("The file is read on your phone only and never uploaded. You check every class before it is added.")
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            HintText("Excel, Word, photos and the Blackboard calendar")
            ComingSoonBadge()
        }
    }
}

@Composable
private fun CalendarContent(
    data: CalendarData,
    month: YearMonth,
    selected: LocalDate,
    reading: Boolean,
    onSelect: (LocalDate) -> Unit,
    onMonth: (YearMonth) -> Unit,
    onOpen: (CalendarEvent) -> Unit,
    padding: PaddingValues,
    header: (@Composable () -> Unit)? = null,
) {
    val byDate = remember(data) { data.activeEvents.groupBy { it.details.date } }
    val notesByDate = remember(data) { data.notes.groupBy { it.date } }
    val day = remember(data, selected) { data.eventsOn(selected) }
    val notes = notesByDate[selected].orEmpty()
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(padding),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        header?.let { item(key = "next-class") { it() } }
        item {
            MonthGrid(month, selected, byDate, notesByDate, onSelect, onMonth)
        }
        item { Legend() }
        item { LastUpdate(data, reading) }
        item {
            Text(
                selected.format(DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ENGLISH)),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        items(notes, key = { "note-" + it.label + it.date }) { NoteRow(it) }
        if (day.isEmpty()) {
            item {
                HintText(if (notes.isEmpty()) "No classes on this day." else "No classes.")
            }
        }
        items(day, key = { it.id }) { event -> EventCard(event, onClick = { onOpen(event) }) }
    }
}

/** Months reachable by swiping: January 2000 to December 2099 (page index = months since 2000). */
private val FIRST_MONTH: YearMonth = YearMonth.of(2000, 1)
private const val MONTH_PAGES = 100 * 12

internal fun pageOf(month: YearMonth): Int =
    ((month.year - FIRST_MONTH.year) * 12 + month.monthValue - 1).coerceIn(0, MONTH_PAGES - 1)

internal fun monthOf(page: Int): YearMonth = FIRST_MONTH.plusMonths(page.toLong())

/**
 * Month grid with horizontal swipe: swipe left for the next month, right for
 * the previous one. The pager follows the finger and settles on a month; it
 * only takes horizontal drags, so the screen still scrolls vertically. The
 * arrows and Today animate the same pager.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MonthGrid(
    month: YearMonth,
    selected: LocalDate,
    byDate: Map<LocalDate, List<CalendarEvent>>,
    notes: Map<LocalDate, List<DayNote>>,
    onSelect: (LocalDate) -> Unit,
    onMonth: (YearMonth) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val pager = rememberPagerState(initialPage = pageOf(month)) { MONTH_PAGES }
    val scope = rememberCoroutineScope()
    // Arrows, Today or a selected day in another month: move the pager smoothly.
    LaunchedEffect(month) {
        val target = pageOf(month)
        if (pager.currentPage != target && !pager.isScrollInProgress) pager.animateScrollToPage(target)
    }
    // A swipe that settles on another month: that month becomes the shown one.
    LaunchedEffect(pager) {
        snapshotFlow { pager.settledPage }.collect { page -> onMonth(monthOf(page)) }
    }
    // The title follows the page under the finger, before the swipe settles.
    val shown = monthOf(pager.currentPage)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { scope.launch { pager.animateScrollToPage(pager.currentPage - 1) } }) {
                Icon(painterResource(R.drawable.ic_chevron_left), contentDescription = "Previous month")
            }
            Text(
                shown.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH) + " " + shown.year,
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = { scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } }) {
                Icon(painterResource(R.drawable.ic_chevron_right), contentDescription = "Next month")
            }
        }
        Row(Modifier.fillMaxWidth()) {
            DayOfWeek.entries.forEach { d ->
                Text(
                    d.getDisplayName(TextStyle.NARROW, Locale.ENGLISH),
                    style = MaterialTheme.typography.labelMedium,
                    color = scheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        HorizontalPager(
            state = pager,
            beyondViewportPageCount = 1,
            key = { it },
            modifier = Modifier.fillMaxWidth(),
        ) { page ->
            MonthDays(monthOf(page), selected, byDate, notes, onSelect)
        }
    }
}

/** The days of one month, always six rows so that every month has the same height while swiping. */
@Composable
private fun MonthDays(
    month: YearMonth,
    selected: LocalDate,
    byDate: Map<LocalDate, List<CalendarEvent>>,
    notes: Map<LocalDate, List<DayNote>>,
    onSelect: (LocalDate) -> Unit,
) {
    val offset = month.atDay(1).dayOfWeek.value - 1
    val today = LocalDate.now()
    Column {
        for (row in 0 until 6) {
            Row(Modifier.fillMaxWidth()) {
                for (col in 0 until 7) {
                    val index = row * 7 + col - offset
                    if (index < 0 || index >= month.lengthOfMonth()) {
                        Box(Modifier.weight(1f).aspectRatio(1f))
                    } else {
                        val date = month.atDay(index + 1)
                        DayCell(
                            date = date,
                            events = byDate[date].orEmpty(),
                            hasNote = notes[date].orEmpty().any { it.kind != DayNoteKind.KEY_DATE },
                            selected = date == selected,
                            today = date == today,
                            onClick = { onSelect(date) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DayCell(
    date: LocalDate,
    events: List<CalendarEvent>,
    hasNote: Boolean,
    selected: Boolean,
    today: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val inPerson = events.count { it.details.delivery != Delivery.ONLINE }
    val online = events.count { it.details.delivery == Delivery.ONLINE }
    val description = buildString {
        append(date.format(DateTimeFormatter.ofPattern("d MMMM", Locale.ENGLISH)))
        if (inPerson > 0) append(", $inPerson in person")
        if (online > 0) append(", $online online")
        if (hasNote) append(", no classes")
    }
    Column(
        modifier
            .aspectRatio(1f)
            .padding(2.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) scheme.primaryContainer else Color.Transparent)
            .then(if (today && !selected) Modifier.border(1.dp, scheme.primary, RoundedCornerShape(12.dp)) else Modifier)
            .clickable(onClick = onClick)
            .semantics { contentDescription = description },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            date.dayOfMonth.toString(),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (today) FontWeight.Bold else FontWeight.Normal,
            color = when {
                selected -> scheme.onPrimaryContainer
                hasNote && events.isEmpty() -> scheme.onSurfaceVariant
                else -> scheme.onSurface
            },
        )
        Row(Modifier.height(8.dp).padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
            repeat(minOf(inPerson, 3)) { InPersonDot() }
            repeat(minOf(online, 3 - minOf(inPerson, 3))) { OnlineDot() }
            if (events.isEmpty() && hasNote) Box(Modifier.size(width = 8.dp, height = 2.dp).background(scheme.outline, RoundedCornerShape(1.dp)))
        }
    }
}

@Composable
private fun InPersonDot(size: Int = 6) = Box(Modifier.size(size.dp).background(MaterialTheme.colorScheme.primary, CircleShape))

@Composable
private fun OnlineDot(size: Int = 6) = Box(Modifier.size(size.dp).border(BorderStroke(1.5.dp, onlineColor()), CircleShape))

/** Online classes use a teal accent, clearly apart from the indigo of in-person classes, in both themes. */
@Composable
internal fun onlineColor(): Color =
    if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) Color(0xFF5ED6C3) else Color(0xFF00796B)

@Composable
private fun Legend() {
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            InPersonDot(8)
            HintText("In person")
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            OnlineDot(8)
            HintText("Online")
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(width = 10.dp, height = 2.dp).background(MaterialTheme.colorScheme.outline, RoundedCornerShape(1.dp)))
            HintText("No classes")
        }
    }
}

@Composable
private fun LastUpdate(data: CalendarData, reading: Boolean) {
    val revision = data.lastRevision ?: return
    val printed = revision.publishedOn?.let { "Timetable updated " + it.format(DAY_MONTH_YEAR) }
    val imported = "imported " + java.time.Instant.ofEpochMilli(revision.importedAt).atZone(ZoneId.systemDefault()).toLocalDate().format(DAY_MONTH_YEAR)
    HintText(if (reading) "Reading the new timetable…" else listOfNotNull(printed, imported).joinToString(" · "))
}

@Composable
private fun NoteRow(note: DayNote) {
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(note.label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            StatusChip(note.kind.label)
        }
    }
}

@Composable
internal fun EventCard(event: CalendarEvent, onClick: () -> Unit, trailing: (@Composable () -> Unit)? = null) {
    val d = event.details
    val scheme = MaterialTheme.colorScheme
    val accent = if (d.delivery == Delivery.ONLINE) onlineColor() else scheme.primary
    Card(
        onClick = onClick,
        colors = CardDefaults.cardColors(containerColor = scheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.heightIn(min = 72.dp).drawBehind { drawRect(accent, size = Size(4.dp.toPx(), size.height)) }) {
            Column(Modifier.width(96.dp).padding(start = 16.dp, top = 12.dp)) {
                Text(d.start?.let(::formatTime) ?: "Time?", style = MaterialTheme.typography.labelLarge, color = if (d.start == null) scheme.error else scheme.onSurface)
                d.end?.let { Text(formatTime(it), style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant) }
            }
            Column(Modifier.weight(1f).padding(top = 10.dp, bottom = 10.dp, end = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(d.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(subtitle(d), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        painterResource(if (d.delivery == Delivery.ONLINE) R.drawable.ic_videocam else R.drawable.ic_place),
                        null,
                        tint = accent,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(d.location ?: "Location not stated", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    StatusChip(d.delivery.label, if (d.delivery == Delivery.ONLINE) ChipTone.SUCCESS else ChipTone.INFO)
                    // Workshops and student activities are named as such, apart from lectures.
                    if (!d.kind.isModuleClass) StatusChip(d.kind.label)
                    if (d.audience == com.lectra.app.calendar.model.Audience.NEW_STUDENTS) StatusChip("New students only", ChipTone.ACCENT)
                    if (event.needsReview) StatusChip("Check details", ChipTone.ERROR)
                    if (event.missingSinceRevision != null) StatusChip("Not in latest timetable")
                    if (!event.corrections.isEmpty) StatusChip("Edited")
                }
            }
            trailing?.invoke()
        }
    }
}

internal fun subtitle(d: EventDetails): String = listOfNotNull(
    d.kind.label + (d.sessionNumber?.let { " $it" } ?: ""),
    d.moduleCode,
    zoneSuffix(d.zone),
).joinToString(" · ")

private fun zoneSuffix(zone: ZoneId): String? =
    if (zone == ZoneId.systemDefault()) null else "Times in " + zone.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)

private val TIME = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)
internal val DAY_MONTH_YEAR: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

internal fun formatTime(time: LocalTime): String = time.format(TIME)

@Composable
private fun EventDetailsSheet(event: CalendarEvent, data: CalendarData, onEdit: () -> Unit, joinSection: @Composable () -> Unit) {
    val d = event.details
    val revision = data.revisions.firstOrNull { it.id == event.lastChangedRevision }
    Column(
        Modifier.fillMaxWidth().verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(d.title, style = MaterialTheme.typography.headlineSmall)
        Text(subtitle(d), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        HorizontalDivider()
        DetailRow("Date", d.date.format(DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.ENGLISH)), EventField.DATE in event.uncertainFields)
        DetailRow(
            "Time",
            if (d.start == null) "Not in the timetable" else formatTime(d.start) + (d.end?.let { " – " + formatTime(it) } ?: "") + " (" + d.zone.id + ")",
            EventField.START in event.uncertainFields,
        )
        DetailRow("Location", (d.location ?: "Not stated") + " · " + d.delivery.label, EventField.LOCATION in event.uncertainFields)
        if (d.lecturer != null) {
            DetailRow("Lecturer", d.lecturer, false)
        } else if (d.kind.isModuleClass) {
            DetailRow("Lecturer", "Not stated", true)
        }
        d.moduleName?.let { DetailRow("Module", "$it (${d.moduleCode})", false) }
        d.sessionCode?.let { DetailRow("Session", it, false) }
        d.classType?.let { DetailRow("Class type", it, false) }
        if (event.needsReview) {
            HintText("Some details are missing or uncertain in the timetable. Check them and correct them if needed.", MaterialTheme.colorScheme.error)
        }
        if (!event.corrections.isEmpty) {
            HintText("Edited by you: " + event.corrections.fields().joinToString { it.label.lowercase() } + ". A newer timetable never overwrites your corrections.")
        }
        event.missingSinceRevision?.let { HintText("This class was not in the latest timetable you imported. It was kept because that timetable looked incomplete or did not cover this date.") }
        HorizontalDivider()
        joinSection()
        HorizontalDivider()
        FutureRow("Recording", "Not linked to a recording")
        HorizontalDivider()
        HintText(
            "From " + (revision?.fileName ?: "your timetable") + ", page ${event.page}" +
                (revision?.publishedOn?.let { " (updated " + it.format(DAY_MONTH_YEAR) + ")" } ?: ""),
        )
        OutlinedButton(onClick = onEdit, modifier = Modifier.fillMaxWidth()) {
            Icon(painterResource(R.drawable.ic_edit), null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Correct details")
        }
    }
}

@Composable
private fun FutureRow(label: String, detail: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            HintText(detail)
        }
        ComingSoonBadge()
    }
}

@Composable
private fun DetailRow(label: String, value: String, uncertain: Boolean) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(88.dp))
        Column(Modifier.weight(1f)) {
            Text(value, style = MaterialTheme.typography.bodyMedium)
            if (uncertain) Text("Check this", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
        }
    }
}

/**
 * Correction of an event's fields. Empty fields keep the timetable's value;
 * input is validated before it is saved.
 */
@Composable
internal fun EditEventDialog(
    source: EventDetails,
    corrections: Corrections,
    uncertain: Set<EventField>,
    onDismiss: () -> Unit,
    onSave: (Corrections) -> Unit,
) {
    val current = corrections.applyTo(source)
    var title by remember { mutableStateOf(current.title) }
    var date by remember { mutableStateOf(current.date.toString()) }
    var start by remember { mutableStateOf(current.start?.toString().orEmpty()) }
    var end by remember { mutableStateOf(current.end?.toString().orEmpty()) }
    var location by remember { mutableStateOf(current.location.orEmpty()) }
    var lecturer by remember { mutableStateOf(current.lecturer.orEmpty()) }
    var delivery by remember { mutableStateOf(current.delivery) }
    val parsedDate = runCatching { LocalDate.parse(date.trim()) }.getOrNull()
    val parsedStart = parseTime(start)
    val parsedEnd = parseTime(end)
    val startValid = start.isBlank() || parsedStart != null
    val endValid = end.isBlank() || parsedEnd != null
    val valid = title.isNotBlank() && title.length <= 120 && parsedDate != null && startValid && endValid &&
        location.length <= 120 && lecturer.length <= 120
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Correct details") },
        text = {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    if (uncertain.isNotEmpty()) HintText("To check: " + uncertain.joinToString { it.label.lowercase() } + ".", MaterialTheme.colorScheme.error)
                }
                item { Field("Title", title, { title = it }, title.isBlank()) }
                item { Field("Date (YYYY-MM-DD)", date, { date = it }, parsedDate == null) }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.weight(1f)) { Field("Start (HH:MM)", start, { start = it }, !startValid) }
                        Box(Modifier.weight(1f)) { Field("End (HH:MM)", end, { end = it }, !endValid) }
                    }
                }
                item { Field("Location", location, { location = it }, false) }
                item { Field("Lecturer", lecturer, { lecturer = it }, false) }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = delivery == Delivery.IN_PERSON, onClick = { delivery = Delivery.IN_PERSON }, label = { Text("In person") })
                        FilterChip(selected = delivery == Delivery.ONLINE, onClick = { delivery = Delivery.ONLINE }, label = { Text("Online") })
                    }
                }
                item { HintText("Times are in ${source.zone.id}. The timetable's own values stay saved: you can restore them.") }
            }
        },
        confirmButton = {
            TextButton(
                enabled = valid,
                onClick = {
                    onSave(
                        Corrections(
                            date = parsedDate?.takeIf { it != source.date },
                            start = parsedStart?.takeIf { it != source.start },
                            end = parsedEnd?.takeIf { it != source.end },
                            title = title.trim().takeIf { it != source.title },
                            lecturer = lecturer.trim().ifEmpty { null }?.takeIf { it != source.lecturer },
                            location = location.trim().ifEmpty { null }?.takeIf { it != source.location },
                            delivery = delivery.takeIf { it != source.delivery },
                        ),
                    )
                },
            ) { Text("Save") }
        },
        dismissButton = {
            Row {
                if (!corrections.isEmpty) TextButton(onClick = { onSave(Corrections.NONE) }) { Text("Restore") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}

@Composable
private fun Field(label: String, value: String, onChange: (String) -> Unit, error: Boolean) {
    OutlinedTextField(
        value = value,
        onValueChange = { onChange(it.take(120)) },
        label = { Text(label) },
        singleLine = true,
        isError = error,
        modifier = Modifier.fillMaxWidth(),
    )
}

internal fun parseTime(text: String): LocalTime? {
    val t = text.trim()
    val m = Regex("""^(\d{1,2})[:.](\d{2})$""").matchEntire(t) ?: return null
    val h = m.groupValues[1].toInt()
    val min = m.groupValues[2].toInt()
    return if (h in 0..23 && min in 0..59) LocalTime.of(h, min) else null
}
