package com.lectra.app.ui.downloads

import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lectra.app.R
import com.lectra.app.media.MediaOutput
import com.lectra.app.ui.components.EmptyState
import com.lectra.app.ui.components.SectionHeader
import com.lectra.app.util.RelativeTime
import com.lectra.app.work.JobOutputRef
import com.lectra.app.work.JobRecord
import com.lectra.app.work.JobState
import com.lectra.app.work.JobStatus
import com.lectra.app.work.ProcessingNotifications
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadsScreen(viewModel: DownloadsViewModel, onOpenTranscript: (JobRecord) -> Unit, onReconnect: (JobRecord) -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val live by viewModel.live.collectAsStateWithLifecycle()
    val waitingForCharger by viewModel.waitingForCharger.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var confirmDelete by remember { mutableStateOf<JobRecord?>(null) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    // Elapsed time ticks every second while a job runs; "x min ago" every 30 s otherwise.
    LaunchedEffect(live.running) {
        while (true) {
            now = System.currentTimeMillis()
            delay(if (live.running) 1_000 else 30_000)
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
    confirmDelete?.let { job -> DeleteDialog(job, viewModel, onDismiss = { confirmDelete = null }) }

    // Remembered (Phase 7.8): a new instance at every recomposition (every second while a
    // job runs) made every row recompose; with a stable one, unchanged rows are skipped.
    val actions = remember(viewModel, context, onOpenTranscript, onReconnect) {
        JobActions(
            cancel = viewModel::cancel,
            move = viewModel::move,
            resume = viewModel::resume,
            savePartial = viewModel::savePartial,
            retry = viewModel::retry,
            openTranscript = onOpenTranscript,
            openFile = { open(context, it) },
            share = { share(context, it) },
            delete = { confirmDelete = it },
            retryUpload = viewModel::retryUpload,
            reconnect = onReconnect,
            openDriveFolder = { job -> job.driveFolderLink?.let { openLink(context, it) } },
            copyDriveLink = { job -> job.driveFolderLink?.let { copyLink(context, it) } },
        )
    }
    // Queue and history rows only show minutes ("2 h ago"): give them a time that changes once a minute.
    val minute = now - now % 60_000

    Scaffold(topBar = { TopAppBar(title = { Text("Downloads") }) }) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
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
            if (waitingForCharger && state.queuedIds.isNotEmpty() && !live.running) {
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Waiting for a charger", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                            FilledTonalButton(onClick = viewModel::startNow) { Text("Start now") }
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
            if (state.loaded && state.inProgress.isEmpty() && state.queue.isEmpty() && state.history.isEmpty()) {
                item {
                    EmptyState(
                        title = if (state.jobs.isEmpty()) "Nothing here yet" else "No matching lectures",
                        body = if (state.jobs.isEmpty()) "Add a lecture from Home. Its progress and files appear here." else "Try another search.",
                    )
                }
            }
            section("In progress", state.inProgress) { job, _ -> JobRow(job, live.takeIf { it.jobId == job.id }, now, -1, 0, actions) }
            section("Queue", state.queue) { job, i -> JobRow(job, null, minute, i, state.queue.size, actions) }
            section("History", state.history) { job, _ -> JobRow(job, null, minute, -1, 0, actions) }
            item { Spacer(Modifier.size(8.dp)) }
        }
    }
}

private class JobActions(
    val cancel: (JobRecord) -> Unit,
    val move: (JobRecord, Int) -> Unit,
    val resume: (JobRecord) -> Unit,
    val savePartial: (JobRecord) -> Unit,
    val retry: (JobRecord) -> Unit,
    val openTranscript: (JobRecord) -> Unit,
    val openFile: (JobOutputRef) -> Unit,
    val share: (JobOutputRef) -> Unit,
    val delete: (JobRecord) -> Unit,
    val retryUpload: (JobRecord) -> Unit,
    val reconnect: (JobRecord) -> Unit,
    val openDriveFolder: (JobRecord) -> Unit,
    val copyDriveLink: (JobRecord) -> Unit,
)

private fun LazyListScope.section(title: String, jobs: List<JobRecord>, row: @Composable (JobRecord, Int) -> Unit) {
    if (jobs.isEmpty()) return
    item(key = "header-$title") { SectionHeader("$title (${jobs.size})", Modifier.padding(top = 4.dp)) }
    item(key = "group-$title") {
        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
            Column {
                jobs.forEachIndexed { i, job ->
                    if (i > 0) HorizontalDivider(Modifier.padding(start = 56.dp))
                    row(job, i)
                }
            }
        }
    }
}

@Composable
private fun JobRow(job: JobRecord, live: JobState?, now: Long, queueIndex: Int, queueSize: Int, actions: JobActions) {
    var menu by remember { mutableStateOf(false) }
    val transcript = job.transcript
    Row(
        Modifier.fillMaxWidth()
            .then(if (transcript != null) Modifier.clickable { actions.openTranscript(job) } else Modifier)
            .heightIn(min = 64.dp)
            .padding(start = 16.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        StatusIcon(job, live)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(com.lectra.app.util.RecordingTitles.withModule(job.title, job.courseName), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                statusLine(job, live, queueIndex, now),
                style = MaterialTheme.typography.bodyMedium,
                color = if (job.status == JobStatus.FAILED || job.status == JobStatus.UPLOAD_FAILED || job.status == JobStatus.AUTH_REQUIRED) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if ((job.status == JobStatus.RUNNING || job.status == JobStatus.UPLOADING) && live != null) {
                LinearProgressIndicator(progress = { live.overallProgress }, modifier = Modifier.fillMaxWidth().padding(top = 2.dp))
                ProcessingNotifications.progressDetails(live, now).take(2).forEach {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Box {
            IconButton(onClick = { menu = true }) { Icon(painterResource(R.drawable.ic_more_vert), "More actions for ${job.title}") }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                val item = @Composable { label: String, action: () -> Unit ->
                    DropdownMenuItem(text = { Text(label) }, onClick = { menu = false; action() })
                }
                when (job.status) {
                    JobStatus.RUNNING -> item("Cancel") { actions.cancel(job) }
                    JobStatus.QUEUED -> {
                        if (queueIndex > 0) item("Move up") { actions.move(job, -1) }
                        if (queueIndex in 0 until queueSize - 1) item("Move down") { actions.move(job, 1) }
                        item("Remove from queue") { actions.cancel(job) }
                    }
                    JobStatus.INTERRUPTED -> {
                        item("Resume") { actions.resume(job) }
                        if (MediaOutput.TRANSCRIPT_TXT in job.outputs) item("Save text so far") { actions.savePartial(job) }
                    }
                    JobStatus.FAILED -> item("Retry") { actions.retry(job) }
                    // A cancelled upload keeps its files: retry only uploads them.
                    JobStatus.CANCELLED -> if (job.processed && job.usesDrive) item("Retry upload") { actions.retryUpload(job) } else item("Retry") { actions.retry(job) }
                    JobStatus.UPLOADING -> item("Cancel upload") { actions.cancel(job) }
                    JobStatus.AUTH_REQUIRED -> item("Reconnect Google Drive") { actions.reconnect(job) }
                    JobStatus.WAITING_FOR_WIFI, JobStatus.UPLOAD_INTERRUPTED, JobStatus.UPLOAD_FAILED ->
                        item(if (job.awaitingAcquisition) "Resume download" else "Retry upload") { actions.retryUpload(job) }
                    JobStatus.COMPLETED -> Unit
                }
                if (job.driveFolderLink != null && job.results.any { it.driveVerified }) {
                    item("Open Drive folder") { actions.openDriveFolder(job) }
                    item("Copy Drive link") { actions.copyDriveLink(job) }
                }
                if (transcript != null) {
                    item(if (transcript.partial) "View partial transcript" else "View transcript") { actions.openTranscript(job) }
                    // A transcript kept only on Drive is shared from the viewer.
                    if (!transcript.localDeleted) item("Share TXT") { actions.share(transcript) }
                }
                job.results.filter { it.output != MediaOutput.TRANSCRIPT_TXT && !it.localDeleted }.forEach { file ->
                    item(if (file.output == MediaOutput.VIDEO_MP4) "Open video" else "Open audio") { actions.openFile(file) }
                }
                if (job.status != JobStatus.RUNNING && job.status != JobStatus.QUEUED && job.status != JobStatus.UPLOADING) item("Delete…") { actions.delete(job) }
            }
        }
    }
}

@Composable
private fun StatusIcon(job: JobRecord, live: JobState?) {
    Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
        when (job.status) {
            JobStatus.RUNNING, JobStatus.UPLOADING ->
                CircularProgressIndicator(progress = { live?.overallProgress ?: 0f }, modifier = Modifier.size(22.dp), strokeWidth = 3.dp)
            else -> Icon(
                painterResource(
                    when (job.status) {
                        JobStatus.QUEUED, JobStatus.WAITING_FOR_WIFI -> R.drawable.ic_schedule
                        JobStatus.INTERRUPTED, JobStatus.UPLOAD_INTERRUPTED -> R.drawable.ic_replay
                        JobStatus.COMPLETED -> if (job.usesDrive) R.drawable.ic_google_drive else R.drawable.ic_check_circle
                        JobStatus.FAILED, JobStatus.UPLOAD_FAILED, JobStatus.AUTH_REQUIRED -> R.drawable.ic_error
                        else -> R.drawable.ic_close
                    },
                ),
                contentDescription = null,
                tint = if (job.status == JobStatus.FAILED || job.status == JobStatus.UPLOAD_FAILED || job.status == JobStatus.AUTH_REQUIRED) {
                    MaterialTheme.colorScheme.error
                } else if (job.status == JobStatus.COMPLETED && job.usesDrive) {
                    // The Google Drive logo keeps its own colours.
                    androidx.compose.ui.graphics.Color.Unspecified
                } else {
                    MaterialTheme.colorScheme.primary
                },
            )
        }
    }
}

private fun statusLine(job: JobRecord, live: JobState?, queueIndex: Int, now: Long): String {
    val outputs = job.outputs.sortedBy { it.ordinal }.joinToString(", ") {
        when (it) {
            MediaOutput.VIDEO_MP4 -> "MP4"
            MediaOutput.AUDIO_M4A -> "M4A"
            MediaOutput.WHISPER_WAV -> "WAV"
            MediaOutput.TRANSCRIPT_TXT -> "TXT"
        }
    }
    val finished = job.finishedAt?.let { RelativeTime.format(it, now) }
    return when (job.status) {
        JobStatus.RUNNING -> live?.let(ProcessingNotifications::progressText) ?: "Starting"
        JobStatus.QUEUED -> "Queued · #${queueIndex + 1} · $outputs" + if (job.awaitingAcquisition) " · from Blackboard" else ""
        JobStatus.INTERRUPTED -> if (job.awaitingAcquisition) "Interrupted · download resumes where it stopped" else "Interrupted · work saved"
        JobStatus.COMPLETED -> listOfNotNull(if (job.usesDrive) "Uploaded" else "Completed", finished, outputs).joinToString(" · ") +
            when {
                job.results.isEmpty() -> " · files deleted"
                job.results.all { it.localDeleted } -> " · on Drive only"
                else -> ""
            }
        JobStatus.UPLOADING -> live?.let(ProcessingNotifications::progressText) ?: "Uploading to Google Drive"
        JobStatus.WAITING_FOR_WIFI -> if (job.awaitingAcquisition) "Waiting for Wi-Fi · download from Blackboard" else "Waiting for Wi-Fi · ${uploadedShare(job)}"
        JobStatus.UPLOAD_INTERRUPTED -> "Upload interrupted · ${uploadedShare(job)}"
        JobStatus.AUTH_REQUIRED -> "Authentication required · reconnect Google Drive"
        JobStatus.UPLOAD_FAILED -> "Upload failed · ${job.message ?: "unknown error"}"
        JobStatus.CANCELLED -> listOfNotNull("Cancelled", finished).joinToString(" · ") +
            if (job.transcript?.partial == true) " · partial text saved" else ""
        JobStatus.FAILED -> "Failed · ${job.message ?: "unknown error"}"
    }
}

@Composable
private fun DeleteDialog(job: JobRecord, viewModel: DownloadsViewModel, onDismiss: () -> Unit) {
    val hasFiles = job.results.isNotEmpty()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Delete \"${job.title}\"?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Remove from history: the entry disappears, the files Lectra created are kept.")
                if (hasFiles) Text("Delete files: the ${job.results.size} file(s) Lectra created are deleted too. This cannot be undone.")
                if (job.status == JobStatus.INTERRUPTED) Text("The saved progress of this job is discarded.")
                Text("The original file you imported is never deleted.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End) {
                TextButton(onClick = { viewModel.removeFromHistory(job); onDismiss() }) { Text("Remove from history") }
                if (hasFiles) {
                    TextButton(onClick = { viewModel.deleteFilesAndHistory(job); onDismiss() }) {
                        Text("Delete files", color = MaterialTheme.colorScheme.error)
                    }
                }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}

private fun uploadedShare(job: JobRecord): String {
    val done = job.results.count { it.driveVerified }
    return "$done of ${job.results.size} files on Drive"
}

private fun openLink(context: Context, link: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, link.toUri())) }
}

private fun copyLink(context: Context, link: String) {
    context.getSystemService(android.content.ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Google Drive folder", link))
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
