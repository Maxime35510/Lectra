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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.ui.graphics.Color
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
import com.lectra.app.acquisition.PermissionRequest
import com.lectra.app.acquisition.PersonalUseTerms
import com.lectra.app.catalog.AccountKey
import com.lectra.app.util.RelativeTime
import com.lectra.app.work.DuplicateCheck
import com.lectra.app.work.SourceKind
import com.lectra.app.model.Availability
import com.lectra.app.model.BlackboardRecording
import com.lectra.app.model.OutputSelection
import com.lectra.app.model.OutputType
import com.lectra.app.model.StorageDestination
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.RadioButton
import androidx.compose.runtime.remember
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
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ProcessScreen(
    media: MediaUiState,
    recording: BlackboardRecording?,
    outputs: OutputSelection,
    queueBusy: Boolean,
    onToggle: (OutputType) -> Unit,
    onFolderPicked: (Uri) -> Unit,
    onDestination: (StorageDestination) -> Unit,
    onConnectDrive: () -> Unit,
    onChooseDriveFolder: (String) -> Unit,
    onUseAccount: (String) -> Unit,
    driveSimulated: Boolean,
    onStart: (allowModelDownload: Boolean) -> Unit,
    /** Queues the recording(s); the download runs in the background. `again` = the student confirmed a duplicate. */
    onStartRecordings: (again: Boolean, onProblem: (String) -> Unit) -> Unit = { _, _ -> },
    /** Other recordings selected in Courses, processed with the same choices. */
    extraRecordings: Int = 0,
    recordingAccountKnown: Boolean = true,
    recordingDuplicate: DuplicateCheck.Result = DuplicateCheck.Result.None,
    /** What must be confirmed for the selected recordings (Phase 7.6); null for a local file. */
    permission: PermissionRequest? = null,
    /** Saves the student's confirmations: modules confirmed, conditions accepted. */
    onConfirmPermission: (modules: Set<String>, conditions: Boolean) -> Unit = { _, _ -> },
    onClose: () -> Unit,
    onConfirmDuplicate: () -> Unit = {},
) {
    val context = LocalContext.current
    BackHandler(onBack = onClose)
    var confirmDownload by rememberSaveable { mutableStateOf(false) }
    var confirmDuplicate by rememberSaveable { mutableStateOf(false) }
    var recordingDuplicateConfirmed by remember(recording?.id) { mutableStateOf(false) }
    var queueing by remember(recording?.id) { mutableStateOf(false) }
    var acquisitionError by remember(recording?.id) { mutableStateOf<String?>(null) }
    var modulesChecked by remember(recording?.id) { mutableStateOf(emptySet<String>()) }
    var conditionsChecked by remember(recording?.id) { mutableStateOf(false) }
    // Every confirmation New lecture asks is ticked; confirmations never fix a recording that cannot be downloaded.
    val permissionReady = permission == null || (
        permission.problem == null &&
            modulesChecked.containsAll(permission.modulesToConfirm.keys) &&
            (!permission.conditionsNeeded || conditionsChecked)
        )
    val recordingDownloadable = recording != null && permission != null && permission.problem == null
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> if (uri != null) onFolderPicked(uri) }
    // Notifications show progress while Lectra is closed. Processing works even
    // if the user refuses them; they are asked once, just before the first job.
    val begin = {
        if (recording != null) {
            acquisitionError = null
            queueing = true
            if (permission != null && (permission.modulesToConfirm.isNotEmpty() || permission.conditionsNeeded)) {
                onConfirmPermission(permission.modulesToConfirm.keys.intersect(modulesChecked), permission.conditionsNeeded && conditionsChecked)
            }
            onStartRecordings(recordingDuplicateConfirmed) { problem -> acquisitionError = problem; queueing = false }
        } else {
            onStart(true)
        }
    }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { begin() }
    val start = { if (needsNotificationPermission(context)) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS) else begin() }

    val done = ((if (recording != null) recordingDuplicate else media.duplicate) as? DuplicateCheck.Result.AlreadyDone)?.job
    if (confirmDuplicate && done != null) {
        AlertDialog(
            onDismissRequest = { confirmDuplicate = false },
            title = { Text("Already processed") },
            text = {
                Text(
                    "Lectra already made these files from this lecture" +
                        (done.finishedAt?.let { " (${RelativeTime.format(it, System.currentTimeMillis()).lowercase()})" } ?: "") +
                        ". You can find them in Downloads. Process it again?",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDuplicate = false
                    if (recording != null) recordingDuplicateConfirmed = true else onConfirmDuplicate()
                    if (media.needsModelDownload) confirmDownload = true else start()
                }) { Text("Process again") }
            },
            dismissButton = { TextButton(onClick = { confirmDuplicate = false }) { Text("Cancel") } },
        )
    }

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
                        acquisitionError != null -> acquisitionError
                        recording != null && permission?.problem != null -> permission.problem
                        recording != null && !permissionReady -> "Confirm the permission above to continue."
                        recording != null && outputs.isEmpty -> "Choose at least one output."
                        recording != null && !recordingAccountKnown -> "Reconnect Blackboard to confirm your account."
                        recording != null && recordingDuplicate is DuplicateCheck.Result.InProgress -> "This recording is already in Downloads."
                        recording != null && !media.destinationReady -> "Connect Google Drive, or choose My phone."
                        media.error != null -> media.error
                        media.inProgressDuplicate -> "This lecture is already in Downloads."
                        media.probe != null && media.selected.isEmpty() -> "Choose at least one output this file supports."
                        !media.destinationReady -> "Connect Google Drive, or choose My phone."
                        media.probe != null && !media.enoughSpace ->
                            "Not enough space: about ${MediaFormatting.bytes(media.requiredBytes)} needed, ${MediaFormatting.bytes(media.freeBytes)} free."
                        else -> null
                    }
                    if (problem != null) Text(problem, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    Button(
                        onClick = {
                            when {
                                media.needsDuplicateConfirmation || (recording != null && recordingDuplicate is DuplicateCheck.Result.AlreadyDone && !recordingDuplicateConfirmed) -> confirmDuplicate = true
                                media.needsModelDownload || (recording != null && outputs.transcript && !media.modelInstalled) -> confirmDownload = true
                                else -> start()
                            }
                        },
                        enabled = if (recording != null) recordingDownloadable && permissionReady && recordingAccountKnown &&
                            recordingDuplicate !is DuplicateCheck.Result.InProgress && !outputs.isEmpty && media.destinationReady && !queueing else media.canQueue,
                        modifier = Modifier.fillMaxWidth().height(56.dp),
                    ) {
                        Text(
                            when {
                                recording != null && queueing -> "Adding to the queue…"
                                recording != null && recordingDownloadable ->
                                    if (extraRecordings > 0) "Start processing ${extraRecordings + 1} recordings" else "Start processing"
                                recording != null -> if (recording.authorizedDownload == Availability.UNAVAILABLE) "Download option off" else "Download not available"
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
                    ListRow(
                        com.lectra.app.util.RecordingTitles.short(recording.title),
                        subtitle = listOfNotNull(
                            ModuleNames.short(recording.courseName),
                            recording.duration.takeIf { it.isNotBlank() },
                            if (extraRecordings > 0) "+ $extraRecordings more selected" else null,
                        ).joinToString(" · "),
                        icon = R.drawable.ic_school,
                    )
                    // Chips wrap to a second line on narrow screens instead of being squeezed.
                    FlowRow(
                        Modifier.padding(start = 56.dp, end = 16.dp, bottom = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        StatusChip(
                            when (recording.authorizedDownload) {
                                Availability.UNAVAILABLE -> "Download option off"
                                Availability.AVAILABLE -> "Download offered"
                                Availability.UNKNOWN -> "Download unavailable"
                            },
                            ChipTone.NEUTRAL,
                        )
                        if (permission?.institutionRoute == true && permission.problem == null) StatusChip("Allowed for revision", ChipTone.INFO)
                        when (recording.captions) {
                            Availability.AVAILABLE -> StatusChip("Captions", ChipTone.NEUTRAL)
                            Availability.UNAVAILABLE -> StatusChip("No captions", ChipTone.NEUTRAL)
                            Availability.UNKNOWN -> Unit
                        }
                    }
                } else {
                    ListRow(
                        media.probe?.displayName ?: if (media.importing) "Importing the shared file…" else if (media.error != null) "File not available" else "Reading the file…",
                        subtitle = media.probe?.let { probe ->
                            if (media.kind == SourceKind.SUBTITLES) {
                                listOfNotNull(
                                    "Captions file",
                                    "${media.captionLines} lines",
                                    MediaFormatting.duration(probe.durationUs).takeIf { probe.durationUs > 0 },
                                ).joinToString(" · ")
                            } else {
                                listOfNotNull(
                                    MediaFormatting.duration(probe.durationUs),
                                    probe.sizeBytes?.let(MediaFormatting::bytes),
                                    if (probe.videoTrack != null) "video" else "audio",
                                ).joinToString(" · ")
                            }
                        },
                        icon = if (media.kind == SourceKind.SUBTITLES) R.drawable.ic_description else R.drawable.ic_upload_file,
                    )
                    if (media.importing) {
                        LinearProgressIndicator(
                            progress = { media.importProgress },
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    } else if (media.probing) {
                        LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp))
                    }
                    if (media.kind == SourceKind.SUBTITLES && media.probe != null) {
                        Text(
                            "The captions are converted to a timestamped transcript. No speech model is needed.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 56.dp, end = 16.dp, bottom = 12.dp),
                        )
                    }
                }
            }

            if (recording != null && permission != null && permission.problem == null &&
                (permission.modulesToConfirm.isNotEmpty() || permission.conditionsNeeded)
            ) {
                PermissionSection(
                    permission = permission,
                    modulesChecked = modulesChecked,
                    conditionsChecked = conditionsChecked,
                    onModule = { id -> modulesChecked = if (id in modulesChecked) modulesChecked - id else modulesChecked + id },
                    onConditions = { conditionsChecked = !conditionsChecked },
                )
            }

            SectionHeader("Outputs")
            RowGroup {
                val hasFile = media.probe != null
                OutputRow("Video (MP4)", outputs.video, media.availability[MediaOutput.VIDEO_MP4].takeIf { hasFile }) { onToggle(OutputType.VIDEO) }
                HorizontalDivider(Modifier.padding(start = 56.dp))
                OutputRow("Audio (M4A)", outputs.audio, media.availability[MediaOutput.AUDIO_M4A].takeIf { hasFile }) { onToggle(OutputType.AUDIO) }
                HorizontalDivider(Modifier.padding(start = 56.dp))
                // A captions file has one possible output: the transcript.
                val captions = media.kind == SourceKind.SUBTITLES && hasFile
                OutputRow("Transcript (TXT)", outputs.transcript || captions, media.availability[MediaOutput.TRANSCRIPT_TXT].takeIf { hasFile }) {
                    if (!captions) onToggle(OutputType.TRANSCRIPT)
                }
            }
            if (outputs.transcript && !media.modelInstalled && recording == null && media.kind == SourceKind.MEDIA) {
                Text(
                    "The first transcript downloads the speech model once (${MediaFormatting.bytes(media.modelSizeBytes)}).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }

            SectionHeader("Save to")
            RowGroup {
                val options = listOf(
                    StorageDestination.PHONE to "My phone",
                    StorageDestination.GOOGLE_DRIVE to "Google Drive",
                    StorageDestination.PHONE_AND_DRIVE to "Phone + Google Drive",
                )
                options.forEachIndexed { i, (destination, label) ->
                    if (i > 0) HorizontalDivider(Modifier.padding(start = 56.dp))
                    Row(
                        Modifier.fillMaxWidth()
                            .selectable(selected = media.destination == destination, role = Role.RadioButton, onClick = { onDestination(destination) })
                            .heightIn(min = 56.dp)
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = media.destination == destination, onClick = null, modifier = Modifier.padding(12.dp))
                        Text(label, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
            RowGroup {
                val destination = media.destination
                val phoneRow = destination != StorageDestination.GOOGLE_DRIVE || !media.preferences.deleteAfterUpload
                if (phoneRow) {
                    ListRow(
                        "Phone folder",
                        subtitle = media.preferences.folderName ?: OutputFolder.DEFAULT_LABEL,
                        icon = R.drawable.ic_folder,
                    ) { TextButton(onClick = { folderPicker.launch(null) }) { Text("Change") } }
                }
                if (destination.usesGoogleDrive) {
                    val account = media.drive.activeAccount
                    if (account == null) {
                        if (phoneRow) HorizontalDivider(Modifier.padding(start = 56.dp))
                        ListRow("Google Drive", subtitle = "Not connected", icon = R.drawable.ic_google_drive, iconTint = androidx.compose.ui.graphics.Color.Unspecified) {
                            TextButton(onClick = onConnectDrive) { Text("Connect") }
                        }
                    } else {
                        var accountMenu by remember { mutableStateOf(false) }
                        if (phoneRow) HorizontalDivider(Modifier.padding(start = 56.dp))
                        ListRow(
                            "Google account",
                            subtitle = com.lectra.app.util.EmailDisplay.wrappable(account.email) + if (driveSimulated) " · simulated (test)" else "",
                            icon = R.drawable.ic_google_drive,
                            iconTint = androidx.compose.ui.graphics.Color.Unspecified,
                        ) {
                            Box {
                                TextButton(onClick = { accountMenu = true }) { Text("Change") }
                                DropdownMenu(expanded = accountMenu, onDismissRequest = { accountMenu = false }) {
                                    media.drive.accounts.forEach { a ->
                                        DropdownMenuItem(text = { Text(a.email) }, onClick = { accountMenu = false; onUseAccount(a.email) })
                                    }
                                    DropdownMenuItem(text = { Text("Add another account") }, onClick = { accountMenu = false; onConnectDrive() })
                                }
                            }
                        }
                        HorizontalDivider(Modifier.padding(start = 56.dp))
                        ListRow("Drive folder", subtitle = account.folderName ?: "My Drive/Lectra", icon = R.drawable.ic_folder) {
                            TextButton(onClick = { onChooseDriveFolder(account.email) }) { Text("Change") }
                        }
                    }
                }
            }
            if (media.destination == StorageDestination.GOOGLE_DRIVE) {
                Text(
                    if (media.preferences.deleteAfterUpload) "The phone copy is deleted once Google Drive confirms the upload (Settings)."
                    else "A phone copy is kept. You can delete it after upload in Settings.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
        }
    }
}

/**
 * Phase 7.6: the institution's written authorization, then what the student
 * confirms. Asked once: confirmations are saved for the module and the
 * institution, and can be withdrawn in Settings.
 */
@Composable
private fun PermissionSection(
    permission: PermissionRequest,
    modulesChecked: Set<String>,
    conditionsChecked: Boolean,
    onModule: (String) -> Unit,
    onConditions: () -> Unit,
) {
    val name = permission.policy?.institutionName ?: "Your institution"
    SectionHeader("Permission")
    RowGroup {
        Text(
            "Collaborate's download option is off, but $name allows students to download lecture recordings for their personal revision.",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp),
        )
        permission.policy?.let { policy ->
            Text(
                "\u201c${policy.statement}\u201d",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
        permission.modulesToConfirm.forEach { (id, module) ->
            ConfirmRow(
                "My lecturer or School confirmed that recordings of ${ModuleNames.short(module)} may be downloaded for personal revision.",
                id in modulesChecked,
            ) { onModule(id) }
        }
        if (permission.conditionsNeeded) ConfirmRow(PersonalUseTerms.TEXT, conditionsChecked, onConditions)
    }
}

@Composable
private fun ConfirmRow(text: String, checked: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = { onToggle() })
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null, modifier = Modifier.padding(12.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(end = 12.dp))
    }
}

@Composable
private fun OutputRow(label: String, checked: Boolean, availability: OutputAvailability?, onToggle: () -> Unit) {
    // An output the file cannot give is skipped when the job starts (MediaViewModel), so it
    // is shown unticked and disabled; the saved choice for other files is not changed.
    val unavailable = availability as? OutputAvailability.Unavailable
    val enabled = unavailable == null
    Column(
        Modifier.fillMaxWidth()
            .toggleable(value = checked && enabled, enabled = enabled, role = Role.Checkbox, onValueChange = { onToggle() })
            .heightIn(min = 56.dp)
            .padding(horizontal = 4.dp, vertical = 4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = checked && enabled, onCheckedChange = null, enabled = enabled, modifier = Modifier.padding(12.dp))
            Text(
                label,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) Color.Unspecified else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (unavailable != null) {
            Text(
                "Not available for this file: ${unavailable.reason}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 52.dp, end = 12.dp, bottom = 8.dp),
            )
        }
    }
}

private fun needsNotificationPermission(context: Context): Boolean =
    Build.VERSION.SDK_INT >= 33 &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
