package com.lectra.app.ui.media

import android.Manifest
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lectra.app.R
import com.lectra.app.media.MediaFormatting
import com.lectra.app.media.MediaOutput
import com.lectra.app.media.MediaOutputFile
import com.lectra.app.media.OutputAvailability
import com.lectra.app.model.OutputType
import com.lectra.app.ui.components.SectionCard
import com.lectra.app.work.JobOutcome
import com.lectra.app.work.JobState
import com.lectra.app.work.ProcessingNotifications

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MediaScreen(viewModel: MediaViewModel, onBack: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val job by viewModel.job.collectAsStateWithLifecycle()
    val context = LocalContext.current
    BackHandler(onBack = onBack)
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.onFileChosen(uri)
    }
    var confirmDownload by rememberSaveable { mutableStateOf(false) }
    var resumeAfterPermission by rememberSaveable { mutableStateOf(false) }
    // Notifications show progress while Lectra is closed. Processing works even
    // if the user refuses them; they are asked once, just before starting.
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (resumeAfterPermission) viewModel.resume(allowModelDownload = true) else viewModel.start(allowModelDownload = true)
    }
    val launch: (Boolean) -> Unit = { resume ->
        resumeAfterPermission = resume
        if (needsNotificationPermission(context)) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else if (resume) {
            viewModel.resume(allowModelDownload = true)
        } else {
            viewModel.start(allowModelDownload = true)
        }
    }

    if (confirmDownload) {
        AlertDialog(
            onDismissRequest = { confirmDownload = false },
            title = { Text("Download the speech model?") },
            text = {
                Text(
                    "Transcription runs entirely on this phone. It needs a one-time download of the English " +
                        "speech model (${MediaFormatting.bytes(state.modelSizeBytes)}). Use Wi-Fi if possible.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDownload = false
                    launch(resumeAfterPermission)
                }) { Text("Download and start") }
            },
            dismissButton = { TextButton(onClick = { confirmDownload = false }) { Text("Not now") } },
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Local media file") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), stringResource(R.string.back))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            state.resumable?.let { checkpoint ->
                if (!job.running) {
                    SectionCard(title = "Interrupted processing") {
                        Text(checkpoint.title, style = MaterialTheme.typography.titleSmall)
                        Text(
                            ProcessingNotifications.interruptedText(checkpoint.title, checkpoint.transcriptProgress),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            "Some phones close apps to free memory or save battery, even during processing. " +
                                "If this happens often, allow Lectra to run in the background in the phone's " +
                                "battery settings, and avoid heavy apps until the transcript is ready.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(onClick = {
                            resumeAfterPermission = true
                            if (MediaOutput.TRANSCRIPT_TXT in checkpoint.outputs && !state.modelInstalled) confirmDownload = true else launch(true)
                        }, modifier = Modifier.fillMaxWidth()) { Text("Resume") }
                        OutlinedButton(onClick = viewModel::savePartialOfInterrupted, modifier = Modifier.fillMaxWidth()) {
                            Text("Save the text transcribed so far")
                        }
                        TextButton(onClick = viewModel::discardInterrupted, modifier = Modifier.fillMaxWidth()) { Text("Discard") }
                    }
                }
            }

            if (job.running) {
                ProgressCard(job, onCancel = viewModel::cancel)
            } else {
                SectionCard(title = "Source") {
                    Text(
                        "Choose an audio or video file you are allowed to use, for example a recording your " +
                            "instructor made downloadable. Lectra never downloads Collaborate recordings whose " +
                            "download is disabled.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedButton(onClick = { picker.launch(arrayOf("video/*", "audio/*")) }, modifier = Modifier.fillMaxWidth()) {
                        Text("Choose a file")
                    }
                    if (state.probing) CircularProgressIndicator()
                    state.probe?.let { probe ->
                        Text(probe.displayName, style = MaterialTheme.typography.titleSmall)
                        Text(
                            listOfNotNull(MediaFormatting.duration(probe.durationUs), probe.sizeBytes?.let(MediaFormatting::bytes))
                                .joinToString(" · "),
                        )
                    }
                }
                state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

                if (state.probe != null) {
                    SectionCard(title = "Outputs") {
                        OutputRow("Video (MP4)", state.outputs.video, state.availability[MediaOutput.VIDEO_MP4]) { viewModel.toggle(OutputType.VIDEO) }
                        OutputRow("Audio (M4A)", state.outputs.audio, state.availability[MediaOutput.AUDIO_M4A]) { viewModel.toggle(OutputType.AUDIO) }
                        OutputRow("Transcript (TXT)", state.outputs.transcript, state.availability[MediaOutput.TRANSCRIPT_TXT]) {
                            viewModel.toggle(OutputType.TRANSCRIPT)
                        }
                        if (MediaOutput.TRANSCRIPT_TXT in state.selected) {
                            Text(
                                if (state.modelInstalled) "English transcription on this phone · speech model ready"
                                else "English transcription on this phone · the speech model (${MediaFormatting.bytes(state.modelSizeBytes)}) is downloaded once when you start",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(
                            "Needs about ${MediaFormatting.bytes(state.requiredBytes)} · ${MediaFormatting.bytes(state.freeBytes)} free",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (state.enoughSpace) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                        )
                        if (!state.enoughSpace) Text("Not enough free space on this phone.", color = MaterialTheme.colorScheme.error)
                        if (state.selected.isEmpty()) Text("Select at least one output.", color = MaterialTheme.colorScheme.error)
                        Button(
                            onClick = {
                                resumeAfterPermission = false
                                if (state.needsModelDownload) confirmDownload = true else launch(false)
                            },
                            enabled = state.canStart,
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Start") }
                        Text(
                            "Processing continues in the background: you can lock the phone or use other apps.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                if (job.outcome != null) ResultCard(job, onDelete = viewModel::deleteResults)
            }
        }
    }
}

@Composable
private fun OutputRow(label: String, checked: Boolean, availability: OutputAvailability?, onToggle: () -> Unit) {
    val available = availability == OutputAvailability.Available
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clickable(enabled = available) { onToggle() },
    ) {
        Checkbox(checked = checked && available, onCheckedChange = { onToggle() }, enabled = available)
        Column {
            Text(label)
            if (availability is OutputAvailability.Unavailable) {
                Text(availability.reason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ProgressCard(job: JobState, onCancel: () -> Unit) {
    SectionCard(title = "Processing") {
        Text(job.title, style = MaterialTheme.typography.titleSmall)
        Text(ProcessingNotifications.progressText(job))
        LinearProgressIndicator(progress = { job.overallProgress }, modifier = Modifier.fillMaxWidth())
        Text(
            "You can lock the phone or use other apps. Progress is shown in the notification.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (job.liveLines.isNotEmpty()) {
            Text("Transcript so far", style = MaterialTheme.typography.titleSmall)
            Text(job.liveLines.joinToString("\n"), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
        }
        OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text("Cancel") }
    }
}

@Composable
private fun ResultCard(job: JobState, onDelete: () -> Unit) {
    val context = LocalContext.current
    val transcript = job.results.firstOrNull { it.output == MediaOutput.TRANSCRIPT_TXT }
    SectionCard(
        title = when (job.outcome) {
            JobOutcome.COMPLETED -> if (transcript != null) "Transcript ready" else "Processing complete"
            JobOutcome.CANCELLED -> "Processing cancelled"
            JobOutcome.INTERRUPTED -> "Processing interrupted"
            else -> "Processing failed"
        },
    ) {
        Text(job.title, style = MaterialTheme.typography.titleSmall)
        job.message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (transcript?.partial == true) Text("The text transcribed before the stop was saved.", style = MaterialTheme.typography.bodySmall)
        job.results.forEach { file ->
            Text("${file.fileName} · ${MediaFormatting.bytes(file.sizeBytes)}", style = MaterialTheme.typography.bodySmall)
        }
        if (job.results.isNotEmpty()) {
            Text("Saved in Downloads/Lectra/ on this phone.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        job.transcriptPreview?.let { preview ->
            Box(
                Modifier.fillMaxWidth().heightIn(max = 320.dp)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.small)
                    .verticalScroll(rememberScrollState()).padding(8.dp),
            ) {
                SelectionContainer { Text(preview, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
            }
        }
        if (transcript?.contentUri != null) {
            Button(onClick = { shareTranscript(context, transcript) }, modifier = Modifier.fillMaxWidth()) { Text("Share transcript") }
        }
        if (job.results.isNotEmpty()) {
            OutlinedButton(onClick = onDelete, modifier = Modifier.fillMaxWidth()) { Text("Delete these files") }
        }
    }
}

private fun needsNotificationPermission(context: Context): Boolean =
    Build.VERSION.SDK_INT >= 33 &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED

private fun shareTranscript(context: Context, file: MediaOutputFile) {
    val uri = file.contentUri?.toUri() ?: return
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, file.fileName)
        clipData = ClipData.newRawUri(file.fileName, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, "Share transcript"))
}
