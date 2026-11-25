package com.lectra.app.ui.downloads

import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lectra.app.R
import com.lectra.app.media.MediaFormatting
import com.lectra.app.media.MediaOutput
import com.lectra.app.ui.components.ChipTone
import com.lectra.app.ui.components.EmptyState
import com.lectra.app.ui.components.HintText
import com.lectra.app.ui.components.StatusChip
import com.lectra.app.work.JobOutputRef
import com.lectra.app.work.JobRecord
import com.lectra.app.work.JobState
import com.lectra.app.work.JobStatus
import com.lectra.app.work.ProcessingNotifications
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadsScreen(viewModel: DownloadsViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val live by viewModel.live.collectAsStateWithLifecycle()
    val waitingForCharger by viewModel.waitingForCharger.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var confirmDelete by remember { mutableStateOf<JobRecord?>(null) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(live.running) {
        while (live.running) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }
    // Plugging the phone in while Lectra is open starts a queue that waits for a charger.
    DisposableEffect(Unit) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) = viewModel.onChargerConnected()
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(Intent.ACTION_POWER_CONNECTED), ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { context.unregisterReceiver(receiver) }
    }

    confirmDelete?.let { job ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Delete the output files?") },
            text = {
                Text(
                    "This deletes ${job.results.size} file(s) created by Lectra for \"${job.title}\" " +
                        "(${job.results.joinToString { it.fileName }}). The original file you imported is not touched. " +
                        "This cannot be undone.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.deleteFiles(job)
                    confirmDelete = null
                }) { Text("Delete files") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Keep") } },
        )
    }

    Scaffold(topBar = { TopAppBar(title = { Text("Downloads") }) }) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                OutlinedTextField(
                    value = state.query,
                    onValueChange = viewModel::setQuery,
                    placeholder = { Text("Search by title") },
                    leadingIcon = { Icon(painterResource(R.drawable.ic_search), null) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DownloadsFilter.entries.forEach { filter ->
                        val count = state.jobs.count {
                            when (filter) {
                                DownloadsFilter.ALL -> true
                                DownloadsFilter.ACTIVE -> it.status.isActive
                                DownloadsFilter.COMPLETED -> it.status == JobStatus.COMPLETED
                            }
                        }
                        FilterChip(
                            selected = state.filter == filter,
                            onClick = { viewModel.setFilter(filter) },
                            label = { Text("${filter.label} ($count)") },
                        )
                    }
                }
            }
            if (waitingForCharger && state.queuedIds.isNotEmpty() && !live.running) {
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Waiting for a charger", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "\"Process while charging only\" is on. Queued jobs start when the phone is plugged in with Lectra open.",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            FilledTonalButton(onClick = viewModel::startNow) { Text("Start now anyway") }
                        }
                    }
                }
            }
            state.message?.let { message ->
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                        Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(message, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                            IconButton(onClick = viewModel::dismissMessage) { Icon(painterResource(R.drawable.ic_close), "Dismiss") }
                        }
                    }
                }
            }
            val visible = state.visible
            if (state.loaded && visible.isEmpty()) {
                item {
                    EmptyState(
                        title = if (state.jobs.isEmpty()) "Nothing here yet" else "No matching jobs",
                        body = if (state.jobs.isEmpty()) "Import a lecture from Home: its progress and files will appear here." else "Try another filter or search.",
                    )
                }
            }
            items(visible, key = { it.id }) { job ->
                JobCard(
                    job = job,
                    live = live.takeIf { it.jobId == job.id && job.status == JobStatus.RUNNING },
                    now = now,
                    queuePosition = state.queuedIds.indexOf(job.id),
                    queueSize = state.queuedIds.size,
                    onCancel = { viewModel.cancel(job) },
                    onMove = { viewModel.move(job, it) },
                    onResume = { viewModel.resume(job) },
                    onSavePartial = { viewModel.savePartial(job) },
                    onRetry = { viewModel.retry(job) },
                    onOpen = { open(context, it) },
                    onShare = { share(context, it) },
                    onDeleteFiles = { confirmDelete = job },
                    onRemove = { viewModel.removeFromHistory(job) },
                )
            }
            item {
                HintText("Google Drive actions (open the Drive folder, copy a link, upload status) arrive with Google Drive support in Phase 6.")
                Spacer(Modifier.size(16.dp))
            }
        }
    }
}

@Composable
private fun JobCard(
    job: JobRecord,
    live: JobState?,
    now: Long,
    queuePosition: Int,
    queueSize: Int,
    onCancel: () -> Unit,
    onMove: (Int) -> Unit,
    onResume: () -> Unit,
    onSavePartial: () -> Unit,
    onRetry: () -> Unit,
    onOpen: (JobOutputRef) -> Unit,
    onShare: (JobOutputRef) -> Unit,
    onDeleteFiles: () -> Unit,
    onRemove: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth().animateContentSize(),
        colors = CardDefaults.cardColors(
            containerColor = if (job.status == JobStatus.RUNNING) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
            else MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(job.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        listOfNotNull(
                            MediaFormatting.duration(job.durationUs).takeIf { job.durationUs > 0 },
                            job.outputs.sortedBy { it.ordinal }.joinToString(" + ") { it.short() },
                            if (job.folderUri == null) "Downloads/Lectra" else "Chosen folder",
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                StatusChip(job.status.label(), job.status.tone())
            }

            when (job.status) {
                JobStatus.RUNNING -> RunningDetails(live, now)
                JobStatus.QUEUED -> HintText(if (queuePosition >= 0) "Position ${queuePosition + 1} of $queueSize in the queue" else "Queued")
                else -> Unit
            }
            job.message?.let { HintText(it, if (job.status == JobStatus.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant) }
            if (job.results.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    job.results.forEach { r ->
                        Text(
                            "${r.fileName} · ${MediaFormatting.bytes(r.sizeBytes)}${if (r.partial) " · partial" else ""}",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            job.finishedAt?.let {
                HintText("Finished ${DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(it))}")
            }

            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                when (job.status) {
                    JobStatus.RUNNING -> OutlinedButton(onClick = onCancel) { Text("Cancel") }
                    JobStatus.QUEUED -> {
                        IconButton(onClick = { onMove(-1) }, enabled = queuePosition > 0) { Icon(painterResource(R.drawable.ic_arrow_up), "Move up") }
                        IconButton(onClick = { onMove(1) }, enabled = queuePosition in 0 until queueSize - 1) {
                            Icon(painterResource(R.drawable.ic_arrow_down), "Move down")
                        }
                        OutlinedButton(onClick = onCancel) { Text("Remove from queue") }
                    }
                    JobStatus.INTERRUPTED -> {
                        FilledTonalButton(onClick = onResume) { Text("Resume") }
                        if (MediaOutput.TRANSCRIPT_TXT in job.outputs) OutlinedButton(onClick = onSavePartial) { Text("Save text so far") }
                        TextButton(onClick = onRemove) { Text("Discard") }
                    }
                    JobStatus.FAILED, JobStatus.CANCELLED -> {
                        FilledTonalButton(onClick = onRetry) { Text("Retry") }
                        TextButton(onClick = onRemove) { Text("Remove") }
                    }
                    JobStatus.COMPLETED -> Unit
                }
                val transcript = job.transcript
                val firstFile = transcript ?: job.results.firstOrNull()
                if (firstFile != null) {
                    FilledTonalButton(onClick = { onOpen(firstFile) }) {
                        Icon(painterResource(R.drawable.ic_open_in_new), null, Modifier.size(18.dp))
                        Text("Open", Modifier.padding(start = 6.dp))
                    }
                }
                if (transcript != null) {
                    OutlinedButton(onClick = { onShare(transcript) }) {
                        Icon(painterResource(R.drawable.ic_share), null, Modifier.size(18.dp))
                        Text("Share TXT", Modifier.padding(start = 6.dp))
                    }
                }
                if (job.results.isNotEmpty() && job.status != JobStatus.RUNNING) {
                    TextButton(onClick = onDeleteFiles) { Text("Delete files") }
                }
                if (job.status == JobStatus.COMPLETED) TextButton(onClick = onRemove) { Text("Remove from history") }
            }
        }
    }
}

@Composable
private fun RunningDetails(live: JobState?, now: Long) {
    if (live == null) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(ProcessingNotifications.progressText(live), style = MaterialTheme.typography.bodyMedium)
        LinearProgressIndicator(progress = { live.overallProgress }, modifier = Modifier.fillMaxWidth())
        ProcessingNotifications.progressDetails(live, now).forEach { HintText(it) }
        if (live.liveLines.isNotEmpty()) {
            SelectionContainer {
                Text(
                    live.liveLines.takeLast(3).joinToString("\n"),
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 6,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private fun MediaOutput.short() = when (this) {
    MediaOutput.VIDEO_MP4 -> "MP4"
    MediaOutput.AUDIO_M4A -> "M4A"
    MediaOutput.WHISPER_WAV -> "WAV"
    MediaOutput.TRANSCRIPT_TXT -> "TXT"
}

private fun JobStatus.label() = when (this) {
    JobStatus.QUEUED -> "Queued"
    JobStatus.RUNNING -> "Processing"
    JobStatus.INTERRUPTED -> "Interrupted"
    JobStatus.COMPLETED -> "Completed"
    JobStatus.CANCELLED -> "Cancelled"
    JobStatus.FAILED -> "Failed"
}

private fun JobStatus.tone() = when (this) {
    JobStatus.RUNNING, JobStatus.QUEUED -> ChipTone.INFO
    JobStatus.COMPLETED -> ChipTone.SUCCESS
    JobStatus.FAILED -> ChipTone.ERROR
    JobStatus.INTERRUPTED -> ChipTone.ACCENT
    JobStatus.CANCELLED -> ChipTone.NEUTRAL
}

private fun open(context: Context, file: JobOutputRef) {
    val intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(file.contentUri.toUri(), file.output.mimeType)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    try {
        context.startActivity(intent)
    } catch (e: ActivityNotFoundException) {
        context.startActivity(Intent.createChooser(intent, "Open with"))
    } catch (e: SecurityException) {
        // The file was deleted or moved outside Lectra: nothing to open.
    }
}

private fun share(context: Context, file: JobOutputRef) {
    val uri = file.contentUri.toUri()
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, file.fileName)
        clipData = ClipData.newRawUri(file.fileName, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, "Share transcript"))
}
