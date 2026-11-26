package com.lectra.app.ui.home

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.lectra.app.R
import com.lectra.app.media.MediaFormatting
import com.lectra.app.media.MediaOutput
import com.lectra.app.media.OutputAvailability
import com.lectra.app.model.BlackboardRecording
import com.lectra.app.model.OutputSelection
import com.lectra.app.model.OutputType
import com.lectra.app.storage.OutputFolder
import com.lectra.app.ui.components.ChipTone
import com.lectra.app.ui.components.ListRow
import com.lectra.app.ui.components.RowGroup
import com.lectra.app.ui.components.SectionHeader
import com.lectra.app.ui.components.StatusChip
import com.lectra.app.ui.media.MediaUiState
import com.lectra.app.util.ModuleNames

/**
 * Processing setup, opened after a source was chosen: the source, the three
 * outputs, where files are saved, and Start processing fixed at the bottom.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProcessScreen(
    media: MediaUiState,
    recording: BlackboardRecording?,
    outputs: OutputSelection,
    queueBusy: Boolean,
    onToggle: (OutputType) -> Unit,
    onFolderPicked: (Uri) -> Unit,
    onStart: (allowModelDownload: Boolean) -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    BackHandler(onBack = onClose)
    var confirmDownload by rememberSaveable { mutableStateOf(false) }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> if (uri != null) onFolderPicked(uri) }
    // Notifications show progress while Lectra is closed. Processing works even
    // if the user refuses them; they are asked once, just before the first job.
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { onStart(true) }
    val start = { if (needsNotificationPermission(context)) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS) else onStart(true) }

    if (confirmDownload) {
        AlertDialog(
            onDismissRequest = { confirmDownload = false },
            title = { Text("Download the speech model?") },
            text = {
                Text(
                    "Transcription runs entirely on this phone. It needs a one-time download of the English speech model " +
                        "(${MediaFormatting.bytes(media.modelSizeBytes)})." +
                        if (media.preferences.wifiOnly) " It waits for Wi-Fi." else " Wi-Fi is recommended.",
                )
            },
            confirmButton = { TextButton(onClick = { confirmDownload = false; start() }) { Text("Download and start") } },
            dismissButton = { TextButton(onClick = { confirmDownload = false }) { Text("Not now") } },
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("New lecture") },
                navigationIcon = { IconButton(onClick = onClose) { Icon(painterResource(R.drawable.ic_close), "Close") } },
            )
        },
        bottomBar = {
            Surface(tonalElevation = 2.dp) {
                Column(Modifier.navigationBarsPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val problem = when {
                        recording != null -> "Blackboard does not offer a download for this recording."
                        media.error != null -> media.error
                        media.probe != null && media.selected.isEmpty() -> "Choose at least one output this file supports."
                        media.probe != null && !media.enoughSpace ->
                            "Not enough space: about ${MediaFormatting.bytes(media.requiredBytes)} needed, ${MediaFormatting.bytes(media.freeBytes)} free."
                        else -> null
                    }
                    if (problem != null) Text(problem, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    Button(
                        onClick = { if (media.needsModelDownload) confirmDownload = true else start() },
                        enabled = recording == null && media.canQueue,
                        modifier = Modifier.fillMaxWidth().height(56.dp),
                    ) {
                        Text(
                            when {
                                recording != null -> "Download not offered"
                                queueBusy -> "Add to queue"
                                else -> "Start processing"
                            },
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                }
            }
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SectionHeader("Source")
            RowGroup {
                if (recording != null) {
                    ListRow(recording.title, subtitle = ModuleNames.short(recording.courseName), icon = R.drawable.ic_school)
                    Row(Modifier.padding(start = 56.dp, bottom = 12.dp)) { StatusChip("Download unavailable", ChipTone.NEUTRAL) }
                } else {
                    ListRow(
                        media.probe?.displayName ?: "Reading the file…",
                        subtitle = media.probe?.let { probe ->
                            listOfNotNull(
                                MediaFormatting.duration(probe.durationUs),
                                probe.sizeBytes?.let(MediaFormatting::bytes),
                                if (probe.videoTrack != null) "video" else "audio",
                            ).joinToString(" · ")
                        },
                        icon = R.drawable.ic_upload_file,
                    )
                    if (media.probing) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp))
                }
            }

            SectionHeader("Outputs")
            RowGroup {
                val hasFile = media.probe != null
                OutputRow("Video (MP4)", outputs.video, media.availability[MediaOutput.VIDEO_MP4].takeIf { hasFile }) { onToggle(OutputType.VIDEO) }
                HorizontalDivider(Modifier.padding(start = 56.dp))
                OutputRow("Audio (M4A)", outputs.audio, media.availability[MediaOutput.AUDIO_M4A].takeIf { hasFile }) { onToggle(OutputType.AUDIO) }
                HorizontalDivider(Modifier.padding(start = 56.dp))
                OutputRow("Transcript (TXT)", outputs.transcript, media.availability[MediaOutput.TRANSCRIPT_TXT].takeIf { hasFile }) {
                    onToggle(OutputType.TRANSCRIPT)
                }
            }
            if (outputs.transcript && !media.modelInstalled && recording == null) {
                Text(
                    "The first transcript downloads the speech model once (${MediaFormatting.bytes(media.modelSizeBytes)}).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }

            RowGroup {
                ListRow(
                    "Saved to",
                    subtitle = media.preferences.folderName ?: OutputFolder.DEFAULT_LABEL,
                    icon = R.drawable.ic_folder,
                ) { TextButton(onClick = { folderPicker.launch(null) }) { Text("Change") } }
            }
        }
    }
}

@Composable
private fun OutputRow(label: String, checked: Boolean, availability: OutputAvailability?, onToggle: () -> Unit) {
    val unavailable = availability as? OutputAvailability.Unavailable
    Column(
        Modifier.fillMaxWidth()
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = { onToggle() })
            .heightIn(min = 56.dp)
            .padding(horizontal = 4.dp, vertical = 4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = checked, onCheckedChange = null, modifier = Modifier.padding(12.dp))
            Text(label, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (checked && unavailable != null) {
            Text(
                "Not possible for this file: ${unavailable.reason}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(start = 52.dp, end = 12.dp, bottom = 8.dp),
            )
        }
    }
}

private fun needsNotificationPermission(context: Context): Boolean =
    Build.VERSION.SDK_INT >= 33 &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
