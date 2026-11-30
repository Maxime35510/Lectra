package com.lectra.app.ui.home

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lectra.app.R
import com.lectra.app.model.BlackboardRecording
import com.lectra.app.ui.components.ListRow
import com.lectra.app.ui.components.RowGroup
import com.lectra.app.ui.components.SectionHeader
import com.lectra.app.ui.drive.DriveUiState
import com.lectra.app.ui.main.LinkNotice
import com.lectra.app.ui.main.MainUiState
import com.lectra.app.util.ModuleNames
import com.lectra.app.util.RelativeTime
import com.lectra.app.web.BlackboardSessionState
import com.lectra.app.web.LectureLinks
import com.lectra.app.work.JobRecord
import com.lectra.app.work.JobStage
import com.lectra.app.work.JobState
import com.lectra.app.work.ProcessingNotifications

data class HomeActions(
    val onConnect: () -> Unit,
    val onBrowseCourses: () -> Unit,
    val onUrlChange: (String) -> Unit,
    /** Validates the pasted link; true when it was accepted (the browser opens). */
    val onOpenLink: () -> Boolean,
    val onFilePicked: (android.net.Uri) -> Unit,
    val onOpenDownloads: () -> Unit,
    val onOpenTranscript: (JobRecord) -> Unit,
    val onConnectDrive: () -> Unit,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    main: MainUiState,
    session: BlackboardSessionState,
    live: JobState,
    interruptedJobs: Int,
    queuedJobs: Int,
    recentTranscripts: List<JobRecord>,
    newRecordings: List<BlackboardRecording>,
    drive: DriveUiState,
    actions: HomeActions,
    /** Learn host of the active institution, for the link error message. */
    learnHost: String? = null,
    /** Unread entries of the Notification Center (the bell's badge). */
    unreadNotifications: Int = 0,
    onOpenNotifications: () -> Unit = {},
    /** The next class card, when the calendar has one. */
    nextClass: (@Composable () -> Unit)? = null,
) = androidx.compose.runtime.CompositionLocalProvider(LocalLearnHost provides learnHost) {
    HomeContent(main, session, live, interruptedJobs, queuedJobs, recentTranscripts, newRecordings, drive, actions, unreadNotifications, onOpenNotifications, nextClass)
}

/** Learn host of the active institution (null while none is chosen). */
private val LocalLearnHost = androidx.compose.runtime.staticCompositionLocalOf<String?> { null }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeContent(
    main: MainUiState,
    session: BlackboardSessionState,
    live: JobState,
    interruptedJobs: Int,
    queuedJobs: Int,
    recentTranscripts: List<JobRecord>,
    newRecordings: List<BlackboardRecording>,
    drive: DriveUiState,
    actions: HomeActions,
    unreadNotifications: Int,
    onOpenNotifications: () -> Unit,
    nextClass: (@Composable () -> Unit)?,
) {
    val signedIn = session == BlackboardSessionState.CONNECTED || session == BlackboardSessionState.SAVED
    var showSources by rememberSaveable { mutableStateOf(false) }
    var showLink by rememberSaveable { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) actions.onFilePicked(uri) }

    if (showSources) {
        ModalBottomSheet(onDismissRequest = { showSources = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            Column(Modifier.navigationBarsPadding().padding(bottom = 16.dp)) {
                Text("Add lecture", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
                if (signedIn) {
                    ListRow("Browse Blackboard", subtitle = "Your courses and recordings", icon = R.drawable.ic_school, onClick = {
                        showSources = false
                        actions.onBrowseCourses()
                    })
                    ListRow("Paste URL", subtitle = "A Blackboard or Collaborate link", icon = R.drawable.ic_link, onClick = {
                        showSources = false
                        showLink = true
                    })
                }
                ListRow("Import local file", subtitle = "Audio, video or captions (VTT, SRT) you may use", icon = R.drawable.ic_upload_file, onClick = {
                    showSources = false
                    picker.launch(arrayOf("video/*", "audio/*", "text/vtt", "application/x-subrip", "application/x-srt", "application/octet-stream"))
                })
                if (!signedIn) {
                    Text(
                        "Connect Blackboard to browse your courses or paste a link.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                    )
                }
            }
        }
    }
    if (showLink) LinkDialog(main, actions, onDismiss = { showLink = false })

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge)
                        Text(stringResource(R.string.tagline), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                actions = { NotificationBell(unreadNotifications, onOpenNotifications) },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { ConnectionStatus(session, drive, actions.onConnect, actions.onConnectDrive) }
            nextClass?.let { card -> item(key = "next-class") { card() } }
            item {
                Button(onClick = { showSources = true }, modifier = Modifier.fillMaxWidth().height(56.dp)) {
                    Icon(painterResource(R.drawable.ic_add), null, Modifier.size(20.dp))
                    Text("Add lecture", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 8.dp))
                }
            }
            if (live.running) item { ActiveJobCard(live, queuedJobs, actions.onOpenDownloads) }
            if (!live.running && interruptedJobs > 0) {
                item {
                    RowGroup {
                        ListRow(
                            if (interruptedJobs == 1) "1 job was interrupted" else "$interruptedJobs jobs were interrupted",
                            subtitle = "The work done so far is saved",
                            icon = R.drawable.ic_replay,
                            onClick = actions.onOpenDownloads,
                        ) { TextButton(onClick = actions.onOpenDownloads) { Text("Resume") } }
                    }
                }
            }
            if (newRecordings.isNotEmpty()) {
                item {
                    SectionHeader("New recordings") { TextButton(onClick = actions.onBrowseCourses) { Text("See all") } }
                    RowGroup {
                        newRecordings.take(3).forEachIndexed { i, r ->
                            if (i > 0) HorizontalDivider(Modifier.padding(start = 56.dp))
                            ListRow(r.title, subtitle = ModuleNames.short(r.courseName), icon = R.drawable.ic_school, onClick = actions.onBrowseCourses)
                        }
                    }
                }
            }
            item {
                SectionHeader("Recent transcripts") {
                    if (recentTranscripts.isNotEmpty()) TextButton(onClick = actions.onOpenDownloads) { Text("See all") }
                }
                RowGroup {
                    if (recentTranscripts.isEmpty()) {
                        ListRow("No transcripts yet", subtitle = "Add a lecture to get your first transcript", icon = R.drawable.ic_description, enabled = false)
                    }
                    recentTranscripts.take(3).forEachIndexed { i, job ->
                        if (i > 0) HorizontalDivider(Modifier.padding(start = 56.dp))
                        ListRow(
                            com.lectra.app.util.RecordingTitles.withModule(job.title, job.courseName),
                            subtitle = listOfNotNull(
                                job.finishedAt?.let { RelativeTime.format(it, System.currentTimeMillis()) },
                                "on Google Drive".takeIf { job.usesDrive && job.allUploaded },
                            ).joinToString(" · ").ifEmpty { null },
                            icon = R.drawable.ic_description,
                            onClick = { actions.onOpenTranscript(job) },
                        )
                    }
                }
            }
            item { Spacer(Modifier.size(8.dp)) }
        }
    }
}

@Composable
private fun ConnectionStatus(session: BlackboardSessionState, drive: DriveUiState, onConnect: () -> Unit, onConnectDrive: () -> Unit) {
    RowGroup {
        ListRow(
            "Blackboard",
            subtitle = when (session) {
                BlackboardSessionState.CONNECTED -> "Connected"
                BlackboardSessionState.SAVED -> "Session saved"
                // NOT_CHECKED only lasts until the session check starts, just after the first frame.
                BlackboardSessionState.CHECKING, BlackboardSessionState.NOT_CHECKED -> "Checking your session…"
                BlackboardSessionState.AUTHENTICATING -> "Signing in…"
                BlackboardSessionState.EXPIRED -> "Session expired"
                BlackboardSessionState.ERROR -> "Could not be reached"
                else -> "Not connected"
            },
            icon = R.drawable.ic_school,
        ) {
            when (session) {
                BlackboardSessionState.CONNECTED, BlackboardSessionState.SAVED -> Unit
                BlackboardSessionState.CHECKING, BlackboardSessionState.AUTHENTICATING, BlackboardSessionState.NOT_CHECKED ->
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                else -> OutlinedButton(onClick = onConnect) { Text("Connect") }
            }
        }
        HorizontalDivider(Modifier.padding(start = 56.dp))
        val account = drive.accounts.activeAccount
        ListRow(
            if (drive.simulated) "Google Drive (simulated)" else "Google Drive",
            subtitle = account?.email ?: "Not connected · optional",
            icon = R.drawable.ic_google_drive,
            iconTint = androidx.compose.ui.graphics.Color.Unspecified,
        ) {
            if (account == null) OutlinedButton(onClick = onConnectDrive, enabled = !drive.busy) { Text("Connect") }
        }
    }
}

@Composable
private fun ActiveJobCard(live: JobState, queued: Int, onOpen: () -> Unit) {
    Card(onClick = onOpen, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                if (live.stage == JobStage.UPLOADING) "Uploading to Google Drive" else "Processing",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            Text(live.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            LinearProgressIndicator(progress = { live.overallProgress }, modifier = Modifier.fillMaxWidth())
            Text(ProcessingNotifications.progressText(live), style = MaterialTheme.typography.bodyMedium)
            ProcessingNotifications.progressDetails(live, System.currentTimeMillis()).forEach {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
            }
            if (queued > 0) Text("$queued more in the queue", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun LinkDialog(state: MainUiState, actions: HomeActions, onDismiss: () -> Unit) {
    val open = { if (actions.onOpenLink()) onDismiss() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Paste URL") },
        text = {
            OutlinedTextField(
                value = state.urlInput,
                onValueChange = actions.onUrlChange,
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.url_label)) },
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
                keyboardActions = KeyboardActions(onGo = { if (state.canDetect) open() }),
            )
        },
        confirmButton = { TextButton(onClick = open, enabled = state.canDetect) { Text("Open in Blackboard") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun urlProblemText(problem: LectureLinks.Problem): String = when (problem) {
    LectureLinks.Problem.EMPTY -> stringResource(R.string.url_error_empty)
    LectureLinks.Problem.TOO_LONG -> stringResource(R.string.url_error_too_long)
    LectureLinks.Problem.MALFORMED -> stringResource(R.string.url_error_malformed)
    LectureLinks.Problem.NOT_HTTPS -> stringResource(R.string.url_error_not_https)
    LectureLinks.Problem.WRONG_HOST -> LocalLearnHost.current?.let { stringResource(R.string.url_error_wrong_host, it) }
        ?: stringResource(R.string.url_error_no_institution)
    LectureLinks.Problem.HAS_CREDENTIALS -> stringResource(R.string.url_error_credentials)
    LectureLinks.Problem.CUSTOM_PORT -> stringResource(R.string.url_error_port)
    LectureLinks.Problem.UNSUPPORTED_COLLABORATE_LINK -> stringResource(R.string.url_error_collaborate_format)
}

/** The discreet bell of Home: opens the Notification Center; the badge counts unread entries. */
@Composable
private fun NotificationBell(unread: Int, onClick: () -> Unit) {
    val description = if (unread == 0) "Notifications" else "Notifications, $unread unread"
    androidx.compose.material3.IconButton(onClick = onClick) {
        androidx.compose.material3.BadgedBox(
            badge = { if (unread > 0) androidx.compose.material3.Badge { Text(if (unread > 99) "99+" else unread.toString()) } },
        ) {
            Icon(painterResource(R.drawable.ic_notifications), contentDescription = description)
        }
    }
}
