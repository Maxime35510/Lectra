package com.lectra.app.ui.media

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.TextButton
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.core.net.toUri
import com.lectra.app.media.MediaOutputFile
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lectra.app.R
import com.lectra.app.media.MediaFormatting
import com.lectra.app.media.MediaOutput
import com.lectra.app.media.OutputAvailability
import com.lectra.app.media.StoragePlanner
import com.lectra.app.ui.components.SectionCard
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MediaScreen(viewModel: MediaViewModel, onBack: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val transcription by viewModel.transcription.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val transcriptSelected = MediaOutput.TRANSCRIPT_TXT in state.selected
    BackHandler(onBack = onBack)
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.onFileChosen(uri)
    }
    // No foreground service yet (Phase 7): keep the screen on while a job runs
    // so Android does not suspend the app mid-way.
    val view = LocalView.current
    DisposableEffect(state.running) {
        view.keepScreenOn = state.running
        onDispose { view.keepScreenOn = false }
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
            SectionCard(title = "Source") {
                Text(
                    "Choose an audio or video file you are allowed to use, for example a recording your " +
                        "instructor made downloadable. Lectra never downloads Collaborate recordings whose " +
                        "download is disabled.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(
                    onClick = { picker.launch(arrayOf("video/*", "audio/*")) },
                    enabled = !state.running,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Choose a file") }
                if (state.probing) CircularProgressIndicator()
                state.probe?.let { probe ->
                    Text(probe.displayName, style = MaterialTheme.typography.titleSmall)
                    Text(
                        listOfNotNull(MediaFormatting.duration(probe.durationUs), probe.sizeBytes?.let(MediaFormatting::bytes))
                            .joinToString(" · "),
                    )
                    probe.tracks.filter { it.isAudio || it.isVideo }.forEach { Text(MediaFormatting.track(it), style = MaterialTheme.typography.bodySmall) }
                }
            }

            if (state.probe != null) {
                SectionCard(title = "Outputs") {
                    MediaOutput.entries.forEach { output ->
                        val availability = state.availability[output]
                        val available = availability == OutputAvailability.Available
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().clickable(enabled = available && !state.running) { viewModel.toggle(output) },
                        ) {
                            Checkbox(
                                checked = output in state.selected,
                                onCheckedChange = { viewModel.toggle(output) },
                                enabled = available && !state.running,
                            )
                            Column {
                                Text(output.label)
                                if (availability is OutputAvailability.Unavailable) {
                                    Text(availability.reason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                    Text(
                        "Needs about ${MediaFormatting.bytes(state.requiredBytes)} · ${MediaFormatting.bytes(state.freeBytes)} free",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (state.enoughSpace) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                    )
                    if (!state.enoughSpace) {
                        Text(
                            "Free at least ${MediaFormatting.bytes(StoragePlanner.SAFETY_MARGIN_BYTES)} more than this to start.",
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    if (transcriptSelected && MediaOutput.WHISPER_WAV !in state.selected) {
                        Text(
                            "The 16 kHz WAV used for transcription is temporary and deleted afterwards. Tick it above to keep it.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                if (transcriptSelected) TranscriptionCard(transcription, viewModel, enabled = !state.running)

                SectionCard(title = "Run") {
                    if (state.running) {
                        val p = state.progress
                        Text(
                            if (p == null) "Starting…"
                            else String.format(Locale.US, "Step %d/%d: %s · %.1f%%", p.stepIndex + 1, p.stepCount, p.output.label, p.fraction * 100),
                        )
                        LinearProgressIndicator(progress = { p?.overall ?: 0f }, modifier = Modifier.fillMaxWidth())
                        Text("Keep Lectra open until processing finishes.", style = MaterialTheme.typography.bodySmall)
                        if (state.liveLines.isNotEmpty()) {
                            Text("Transcript so far", style = MaterialTheme.typography.titleSmall)
                            Text(
                                state.liveLines.joinToString("\n"),
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                        OutlinedButton(onClick = viewModel::cancel, modifier = Modifier.fillMaxWidth()) { Text("Cancel") }
                    } else {
                        val modelMissing = transcriptSelected && !transcription.ready
                        if (modelMissing) {
                            Text("Download the selected Whisper model to start.", color = MaterialTheme.colorScheme.error)
                        }
                        Button(
                            onClick = viewModel::start,
                            enabled = state.canStart && !modelMissing,
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Start") }
                    }
                }
            }

            if (state.cancelled) {
                Text(
                    if (state.transcriptResult?.partial == true) "Processing cancelled. The transcript so far was saved; other partial files were deleted."
                    else "Processing cancelled. Partial files were deleted.",
                )
            }
            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

            if (state.results.isNotEmpty()) {
                SectionCard(title = "Results") {
                    state.results.forEach { file ->
                        Text(file.fileName, style = MaterialTheme.typography.titleSmall)
                        Text(
                            "${file.output.label} · ${MediaFormatting.bytes(file.sizeBytes)} · " +
                                String.format(Locale.US, "processed in %.1f s", file.elapsedMs / 1000.0),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        if (file.partial) {
                            Text("Partial transcript (processing did not finish)", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        }
                        file.transcript?.let { r ->
                            Text(
                                String.format(
                                    Locale.US, "%s · %s audio · %.1f× real time · %d segments · %d threads",
                                    r.modelId, MediaFormatting.duration(r.audioMs * 1000), r.speedFactor, r.segments, r.threads,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        file.wavReport?.let { r ->
                            Text(
                                "${r.sampleRate / 1000} kHz mono · ${MediaFormatting.duration(r.durationUs)} · " +
                                    "peak ${MediaFormatting.level(r.peakDbfs)} · RMS ${MediaFormatting.level(r.rmsDbfs)}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                    Text(
                        "Saved in Downloads/Lectra/ on this phone. Delete removes them from there.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    state.transcriptResult?.let { transcript ->
                        state.transcriptPreview?.let { preview ->
                            Text("Transcript preview", style = MaterialTheme.typography.titleSmall)
                            Box(
                                Modifier.fillMaxWidth().heightIn(max = 320.dp)
                                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.small)
                                    .verticalScroll(rememberScrollState()).padding(8.dp),
                            ) {
                                SelectionContainer {
                                    Text(preview, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                                }
                            }
                        }
                        Button(
                            onClick = { shareTranscript(context, transcript) },
                            enabled = transcript.contentUri != null,
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Share transcript") }
                    }
                    OutlinedButton(onClick = viewModel::deleteResults, modifier = Modifier.fillMaxWidth()) { Text("Delete these files") }
                }
            }
        }
    }
}

private fun shareTranscript(context: Context, file: MediaOutputFile) {
    val uri = file.contentUri?.toUri() ?: return
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, file.fileName)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, "Share transcript"))
}

@Composable
private fun TranscriptionCard(t: TranscriptionUiState, viewModel: MediaViewModel, enabled: Boolean) {
    SectionCard(title = "Transcription (on this phone)") {
        Text(
            "Whisper runs entirely on the phone. Models are downloaded once from Hugging Face " +
                "(whisper.cpp project) and checked with SHA-256.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        t.models.forEach { status ->
            val model = status.model
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                RadioButton(
                    selected = t.selectedModelId == model.id,
                    onClick = { viewModel.selectModel(model.id) },
                    enabled = enabled,
                )
                Column(Modifier.weight(1f)) {
                    Text("${model.displayName} · ${MediaFormatting.bytes(model.sizeBytes)}")
                    val stateText = when {
                        status.installed -> "Ready (verified)"
                        status.downloading -> String.format(
                            Locale.US, "Downloading… %.0f%%", 100.0 * status.downloadedBytes / model.sizeBytes,
                        )
                        status.downloadedBytes > 0 -> "Partly downloaded (${MediaFormatting.bytes(status.downloadedBytes)})"
                        else -> "Not downloaded"
                    }
                    Text("${model.note} · $stateText", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                when {
                    status.downloading -> TextButton(onClick = viewModel::cancelDownload) { Text("Pause") }
                    status.installed -> TextButton(onClick = { viewModel.deleteModel(model.id) }, enabled = enabled) { Text("Delete") }
                    else -> TextButton(
                        onClick = { viewModel.downloadModel(model.id) },
                        enabled = enabled && t.models.none { it.downloading },
                    ) { Text(if (status.downloadedBytes > 0) "Resume" else "Download") }
                }
            }
            if (status.downloading) {
                LinearProgressIndicator(
                    progress = { (status.downloadedBytes.toFloat() / model.sizeBytes).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        t.modelError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }

        if (t.selected?.model?.englishOnly == false) {
            Text("Language", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("en" to "English", "fr" to "French", "auto" to "Auto-detect").forEach { (code, label) ->
                    FilterChip(
                        selected = t.language == code,
                        onClick = { viewModel.setLanguage(code) },
                        label = { Text(label) },
                        enabled = enabled,
                    )
                }
            }
        }

        OutlinedTextField(
            value = t.prompt,
            onValueChange = viewModel::setPrompt,
            label = { Text("Vocabulary hints") },
            supportingText = { Text("Spellings Whisper should keep, e.g. Python, Cyber Security, SQL injection.") },
            enabled = enabled,
            modifier = Modifier.fillMaxWidth(),
        )

        Text("CPU threads", style = MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TranscriptionUiState.THREAD_CHOICES.forEach { n ->
                FilterChip(
                    selected = t.threads == n,
                    onClick = { viewModel.setThreads(n) },
                    label = { Text("$n") },
                    enabled = enabled,
                )
            }
        }
    }
}
