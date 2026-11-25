package com.lectra.app.ui.media

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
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
                    if (state.running) {
                        val p = state.progress
                        Text(
                            if (p == null) "Starting…"
                            else String.format(Locale.US, "Step %d/%d: %s · %.0f%%", p.stepIndex + 1, p.stepCount, p.output.label, p.fraction * 100),
                        )
                        LinearProgressIndicator(progress = { p?.overall ?: 0f }, modifier = Modifier.fillMaxWidth())
                        Text("Keep Lectra open until processing finishes.", style = MaterialTheme.typography.bodySmall)
                        OutlinedButton(onClick = viewModel::cancel, modifier = Modifier.fillMaxWidth()) { Text("Cancel") }
                    } else {
                        Button(onClick = viewModel::start, enabled = state.canStart, modifier = Modifier.fillMaxWidth()) { Text("Start") }
                    }
                }
            }

            if (state.cancelled) Text("Processing cancelled. Partial files were deleted.")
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
                    OutlinedButton(onClick = viewModel::deleteResults, modifier = Modifier.fillMaxWidth()) { Text("Delete these files") }
                }
            }
        }
    }
}
