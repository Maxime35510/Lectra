package com.lectra.app.ui.home

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.lectra.app.R
import com.lectra.app.media.MediaFormatting
import com.lectra.app.media.MediaOutput
import com.lectra.app.media.OutputAvailability
import com.lectra.app.model.BlackboardRecording
import com.lectra.app.model.OutputType
import com.lectra.app.model.StorageDestination
import com.lectra.app.ui.components.ChipTone
import com.lectra.app.ui.components.HintText
import com.lectra.app.ui.components.SectionCard
import com.lectra.app.ui.components.StatusChip
import com.lectra.app.ui.main.LinkNotice
import com.lectra.app.ui.main.MainUiState
import com.lectra.app.ui.media.MediaUiState
import com.lectra.app.web.BlackboardSessionState
import com.lectra.app.web.LectureLinks
import com.lectra.app.work.JobState
import com.lectra.app.work.ProcessingNotifications

data class HomeActions(
    val onConnect: () -> Unit,
    val onBrowseCourses: () -> Unit,
    val onUrlChange: (String) -> Unit,
    val onDetectLecture: () -> Unit,
    val onFilePicked: (android.net.Uri) -> Unit,
    val onClearFile: () -> Unit,
    val onClearRecording: () -> Unit,
    val onOutputToggled: (OutputType) -> Unit,
    val onEnqueue: (allowModelDownload: Boolean) -> Unit,
    val onOpenDownloads: () -> Unit,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    main: MainUiState,
    media: MediaUiState,
    session: BlackboardSessionState,
    live: JobState,
    interruptedJobs: Int,
    queuedJobs: Int,
    actions: HomeActions,
) {
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) actions.onFilePicked(uri) }
    var confirmDownload by rememberSaveable { mutableStateOf(false) }
    // Notifications show progress while Lectra is closed. Processing works even
    // if the user refuses them; they are asked once, just before the first job.
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        actions.onEnqueue(true)
    }
    val enqueue = {
        if (needsNotificationPermission(context)) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS) else actions.onEnqueue(true)
    }

    if (confirmDownload) {
        AlertDialog(
            onDismissRequest = { confirmDownload = false },
            title = { Text("Download the speech model?") },
            text = {
                Text(
                    "Transcription runs entirely on this phone. It needs a one-time download of the English speech model " +
                        "(${MediaFormatting.bytes(media.modelSizeBytes)})." +
                        if (media.preferences.wifiOnly) " \"Wi-Fi only\" is on: the download waits for Wi-Fi." else " Use Wi-Fi if possible.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDownload = false
                    enqueue()
                }) { Text("Download and continue") }
            },
            dismissButton = { TextButton(onClick = { confirmDownload = false }) { Text("Not now") } },
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(title = {
                Column {
                    Text(stringResource(R.string.app_name))
                    Text(stringResource(R.string.tagline), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            })
        },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (live.running) ActiveJobCard(live, queuedJobs, actions.onOpenDownloads)
            if (!live.running && interruptedJobs > 0) {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(if (interruptedJobs == 1) "1 job was interrupted" else "$interruptedJobs jobs were interrupted", style = MaterialTheme.typography.titleSmall)
                        Text("The phone stopped Lectra. The work done so far is saved.", style = MaterialTheme.typography.bodySmall)
                        FilledTonalButton(onClick = actions.onOpenDownloads) { Text("Resume in Downloads") }
                    }
                }
            }

            BlackboardCard(main, session, actions)

            SectionCard(title = "Local file", icon = R.drawable.ic_upload_file) {
                HintText("An audio or video file you are allowed to use, for example a recording your instructor made downloadable.")
                OutlinedButton(onClick = { picker.launch(arrayOf("video/*", "audio/*")) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Import local media file")
                }
            }

            val hasFile = media.probing || media.probe != null || media.error != null
            AnimatedVisibility(visible = hasFile) { LocalFileCard(media, actions.onClearFile) }
            AnimatedVisibility(visible = !hasFile && main.selectedRecording != null) {
                main.selectedRecording?.let { RecordingCard(it, actions.onClearRecording) }
            }

            OutputsCard(main, media, hasFile, actions.onOutputToggled)
            DestinationCard()

            if (hasFile) {
                val running = live.running || queuedJobs > 0
                Button(
                    onClick = { if (media.needsModelDownload) confirmDownload = true else enqueue() },
                    enabled = media.canQueue,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (running) "Add to queue" else "Start processing") }
                when {
                    media.probe != null && media.selected.isEmpty() -> HintText("Choose at least one output this file supports.", MaterialTheme.colorScheme.error)
                    media.probe != null && !media.enoughSpace -> HintText(
                        "Not enough free space: about ${MediaFormatting.bytes(media.requiredBytes)} needed, ${MediaFormatting.bytes(media.freeBytes)} free.",
                        MaterialTheme.colorScheme.error,
                    )
                    media.probe != null -> HintText(
                        "Saved to ${media.preferences.folderName ?: "Downloads/Lectra"}. Progress continues in the background and in Downloads.",
                    )
                }
            } else if (main.selectedRecording != null) {
                Button(onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth()) { Text("Download not offered") }
            }
            Spacer(Modifier.size(8.dp))
        }
    }
}

@Composable
private fun ActiveJobCard(live: JobState, queued: Int, onOpen: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(live.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(ProcessingNotifications.progressText(live), style = MaterialTheme.typography.bodyMedium)
            LinearProgressIndicator(progress = { live.overallProgress }, modifier = Modifier.fillMaxWidth())
            ProcessingNotifications.progressDetails(live, System.currentTimeMillis()).forEach { HintText(it) }
            if (queued > 0) HintText("$queued more in the queue")
            TextButton(onClick = onOpen) { Text("Show in Downloads") }
        }
    }
}

@Composable
private fun BlackboardCard(main: MainUiState, session: BlackboardSessionState, actions: HomeActions) {
    val signedIn = session == BlackboardSessionState.CONNECTED || session == BlackboardSessionState.SAVED || session == BlackboardSessionState.CHECKING
    var showLink by rememberSaveable { mutableStateOf(false) }
    SectionCard(title = stringResource(R.string.section_blackboard), icon = R.drawable.ic_school) {
        if (!signedIn) {
            Text(
                when (session) {
                    BlackboardSessionState.EXPIRED -> "Your Blackboard session expired. Sign in again to browse your courses."
                    BlackboardSessionState.ERROR -> "Blackboard could not be reached. Check the connection and sign in again."
                    BlackboardSessionState.AUTHENTICATING -> "Signing in…"
                    else -> "Sign in with your institution's account to browse your courses and recordings."
                },
                style = MaterialTheme.typography.bodyMedium,
            )
            Button(onClick = actions.onConnect, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.connect_blackboard)) }
            return@SectionCard
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (session == BlackboardSessionState.CHECKING) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
            HintText(
                when (session) {
                    BlackboardSessionState.CHECKING -> "Checking your session…"
                    BlackboardSessionState.SAVED -> "Session saved on this phone."
                    else -> "Connected."
                },
            )
        }
        // No Blackboard control until the session is known to work.
        if (session == BlackboardSessionState.CHECKING) return@SectionCard
        FilledTonalButton(onClick = actions.onBrowseCourses, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.browse_courses)) }
        OutlinedButton(onClick = { showLink = !showLink }, modifier = Modifier.fillMaxWidth()) { Text("Paste URL") }
        AnimatedVisibility(visible = showLink || main.urlInput.isNotEmpty()) { LinkField(main, actions) }
    }
}

@Composable
private fun LinkField(state: MainUiState, actions: HomeActions) {
    val focusManager = LocalFocusManager.current
    val detect = {
        focusManager.clearFocus()
        actions.onDetectLecture()
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = state.urlInput,
            onValueChange = actions.onUrlChange,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.url_label)) },
            placeholder = { Text(stringResource(R.string.url_placeholder)) },
            leadingIcon = { Icon(painterResource(R.drawable.ic_link), null) },
            singleLine = true,
            isError = state.urlProblem != null,
            supportingText = {
                Text(
                    when {
                        state.urlProblem != null -> urlProblemText(state.urlProblem)
                        state.linkNotice == LinkNotice.ACCESS_TOKEN_REMOVED -> stringResource(R.string.url_access_token_removed)
                        state.linkNotice == LinkNotice.SHARED_LINK_RECEIVED -> stringResource(R.string.url_received_from_share)
                        state.linkNotice == LinkNotice.SHARED_TEXT_WITHOUT_LINK -> stringResource(R.string.url_share_without_link)
                        else -> stringResource(R.string.url_helper)
                    },
                )
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(onGo = { if (state.canDetect) detect() }),
        )
        Button(onClick = detect, enabled = state.canDetect, modifier = Modifier.fillMaxWidth()) { Text("Open in Blackboard") }
    }
}

@Composable
private fun urlProblemText(problem: LectureLinks.Problem): String = when (problem) {
    LectureLinks.Problem.EMPTY -> stringResource(R.string.url_error_empty)
    LectureLinks.Problem.TOO_LONG -> stringResource(R.string.url_error_too_long)
    LectureLinks.Problem.MALFORMED -> stringResource(R.string.url_error_malformed)
    LectureLinks.Problem.NOT_HTTPS -> stringResource(R.string.url_error_not_https)
    LectureLinks.Problem.WRONG_HOST -> stringResource(R.string.url_error_wrong_host, LectureLinks.BLACKBOARD_HOST, LectureLinks.COLLABORATE_HOST)
    LectureLinks.Problem.HAS_CREDENTIALS -> stringResource(R.string.url_error_credentials)
    LectureLinks.Problem.CUSTOM_PORT -> stringResource(R.string.url_error_port)
    LectureLinks.Problem.UNSUPPORTED_COLLABORATE_LINK -> stringResource(R.string.url_error_collaborate_format)
}

@Composable
private fun LocalFileCard(media: MediaUiState, onClear: () -> Unit) {
    SelectedCard(title = media.probe?.displayName ?: "Reading the file…", onClear = onClear) {
        when {
            media.probing -> LinearProgressIndicator(Modifier.fillMaxWidth())
            media.error != null -> HintText(media.error, MaterialTheme.colorScheme.error)
            media.probe != null -> {
                val probe = media.probe
                HintText(
                    listOfNotNull(
                        MediaFormatting.duration(probe.durationUs),
                        probe.sizeBytes?.let(MediaFormatting::bytes),
                        probe.videoTrack?.let { "video" },
                        probe.audioTrack?.let { "audio" },
                    ).joinToString(" · "),
                )
            }
        }
    }
}

@Composable
private fun RecordingCard(recording: BlackboardRecording, onClear: () -> Unit) {
    SelectedCard(title = recording.title, onClear = onClear) {
        HintText(listOf(recording.courseName, recording.date, recording.duration).filter { it.isNotBlank() }.joinToString(" · "))
        StatusChip("Download unavailable", ChipTone.NEUTRAL)
        HintText(
            "Blackboard does not offer a download for this recording, so Lectra cannot process it. You can watch it in Courses. " +
                "If your instructor provides the file, import it as a local file.",
        )
    }
}

@Composable
private fun SelectedCard(title: String, onClear: () -> Unit, content: @Composable () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f))) {
        Column(Modifier.padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Selected", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary)
                    Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = onClear) { Icon(painterResource(R.drawable.ic_close), "Remove selection") }
            }
            Column(Modifier.padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { content() }
        }
    }
}

@Composable
private fun OutputsCard(main: MainUiState, media: MediaUiState, hasFile: Boolean, onToggle: (OutputType) -> Unit) {
    SectionCard(title = stringResource(R.string.section_outputs), icon = R.drawable.ic_description) {
        Column {
            OutputRow(stringResource(R.string.output_video), main.outputs.video, media.availability[MediaOutput.VIDEO_MP4].takeIf { hasFile }) { onToggle(OutputType.VIDEO) }
            OutputRow(stringResource(R.string.output_audio), main.outputs.audio, media.availability[MediaOutput.AUDIO_M4A].takeIf { hasFile }) { onToggle(OutputType.AUDIO) }
            OutputRow(stringResource(R.string.output_transcript), main.outputs.transcript, media.availability[MediaOutput.TRANSCRIPT_TXT].takeIf { hasFile }) {
                onToggle(OutputType.TRANSCRIPT)
            }
        }
        if (main.outputs.isEmpty) HintText(stringResource(R.string.outputs_empty_error), MaterialTheme.colorScheme.error)
        if (main.outputs.transcript && !media.modelInstalled) {
            HintText("The first transcript needs a one-time download of the speech model (${MediaFormatting.bytes(media.modelSizeBytes)}).")
        }
    }
}

@Composable
private fun OutputRow(label: String, checked: Boolean, availability: OutputAvailability?, onToggle: () -> Unit) {
    val unavailable = availability as? OutputAvailability.Unavailable
    Column(
        Modifier.fillMaxWidth()
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = { onToggle() })
            .padding(vertical = 2.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = checked, onCheckedChange = null)
            Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 12.dp))
        }
        if (checked && unavailable != null) {
            HintText("Not possible for this file: ${unavailable.reason}", MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun DestinationCard() {
    SectionCard(title = stringResource(R.string.section_destination), icon = R.drawable.ic_folder) {
        val options = listOf(
            StorageDestination.PHONE to stringResource(R.string.destination_phone),
            StorageDestination.GOOGLE_DRIVE to stringResource(R.string.destination_drive),
            StorageDestination.PHONE_AND_DRIVE to stringResource(R.string.destination_both),
        )
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            options.forEachIndexed { index, (destination, label) ->
                SegmentedButton(
                    selected = destination == StorageDestination.PHONE,
                    onClick = {},
                    enabled = destination == StorageDestination.PHONE,
                    shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                ) { Text(label) }
            }
        }
        HintText("Google Drive and Both are not available yet: they arrive with Google Drive support (Phase 6).")
    }
}

private fun needsNotificationPermission(context: Context): Boolean =
    Build.VERSION.SDK_INT >= 33 &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
