package com.lectra.app.ui.settings

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import com.lectra.app.BuildConfig
import com.lectra.app.R
import com.lectra.app.media.MediaFormatting
import com.lectra.app.settings.ThemeMode
import com.lectra.app.storage.OutputFolder
import com.lectra.app.ui.components.ListRow
import com.lectra.app.ui.components.RowGroup
import com.lectra.app.ui.components.SectionHeader
import com.lectra.app.ui.components.SwitchRow
import com.lectra.app.model.StorageDestination
import com.lectra.app.ui.drive.DriveUiState
import com.lectra.app.web.BlackboardSessionState

/** Google Drive actions; Google's own screens are launched by the activity. */
class DriveActions(
    val connect: () -> Unit,
    val setActive: (String) -> Unit,
    val chooseFolder: (String) -> Unit,
    val useDefaultFolder: (String) -> Unit,
    val disconnect: (String) -> Unit,
    val dismissMessage: () -> Unit,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    sessionState: BlackboardSessionState,
    onConnectBlackboard: () -> Unit,
    onDisconnectBlackboard: () -> Unit,
    drive: DriveUiState,
    driveActions: DriveActions,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val prefs = state.preferences
    val context = LocalContext.current
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) viewModel.onFolderPicked(uri)
    }
    var confirmDisconnect by remember { mutableStateOf(false) }
    var confirmDriveDisconnect by remember { mutableStateOf<String?>(null) }
    confirmDriveDisconnect?.let { email ->
        AlertDialog(
            onDismissRequest = { confirmDriveDisconnect = null },
            title = { Text("Disconnect $email?") },
            text = {
                Text(
                    "Lectra loses access to this account's Drive. Files already uploaded stay in Google Drive. " +
                        "Lectures waiting to upload to this account will ask you to reconnect it.",
                )
            },
            confirmButton = { TextButton(onClick = { confirmDriveDisconnect = null; driveActions.disconnect(email) }) { Text("Disconnect") } },
            dismissButton = { TextButton(onClick = { confirmDriveDisconnect = null }) { Text("Cancel") } },
        )
    }
    LaunchedEffect(Unit) { viewModel.refreshStorage() }
    val signedIn = sessionState == BlackboardSessionState.CONNECTED || sessionState == BlackboardSessionState.SAVED

    if (confirmDisconnect) {
        AlertDialog(
            onDismissRequest = { confirmDisconnect = false },
            title = { Text("Disconnect Blackboard?") },
            text = { Text("You will need to sign in again to browse your courses. Your files and history are kept.") },
            confirmButton = { TextButton(onClick = { confirmDisconnect = false; onDisconnectBlackboard() }) { Text("Disconnect") } },
            dismissButton = { TextButton(onClick = { confirmDisconnect = false }) { Text("Cancel") } },
        )
    }

    Scaffold(topBar = { TopAppBar(title = { Text(stringResource(R.string.settings)) }) }) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            (drive.message ?: state.message)?.let { message ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                    IconButton(onClick = { viewModel.dismissMessage(); driveActions.dismissMessage() }) { Icon(painterResource(R.drawable.ic_close), "Dismiss") }
                }
            }

            SectionHeader("Accounts")
            RowGroup {
                ListRow("Blackboard", subtitle = sessionText(sessionState), icon = R.drawable.ic_school) {
                    if (signedIn) TextButton(onClick = { confirmDisconnect = true }) { Text("Disconnect") }
                    else TextButton(onClick = onConnectBlackboard) { Text("Connect") }
                }
                drive.accounts.accounts.forEach { account ->
                    val active = account.email.equals(drive.accounts.active, ignoreCase = true)
                    Divider()
                    ListRow(
                        if (drive.simulated) "Google Drive (simulated)" else "Google Drive",
                        subtitle = account.email + if (active) " · default for new lectures" else " · tap to make default",
                        icon = R.drawable.ic_cloud,
                        onClick = if (active) null else ({ driveActions.setActive(account.email) }),
                    ) { TextButton(onClick = { confirmDriveDisconnect = account.email }) { Text("Disconnect") } }
                }
                Divider()
                ListRow(
                    if (drive.accounts.accounts.isEmpty()) "Connect Google Drive" else "Add another Google account",
                    subtitle = "Access only to the files Lectra creates or you pick",
                    icon = R.drawable.ic_add,
                    enabled = !drive.busy,
                    onClick = driveActions.connect,
                )
            }

            PersonalUseSection()

            SectionHeader("Storage")
            RowGroup {
                val folderProblem = when (state.folderState) {
                    OutputFolder.State.PERMISSION_LOST -> "Access lost: choose the folder again"
                    OutputFolder.State.MISSING -> "Folder not found: choose another one"
                    else -> null
                }
                ListRow(
                    "Phone folder",
                    subtitle = folderProblem ?: (prefs.folderName ?: OutputFolder.DEFAULT_LABEL),
                    subtitleColor = if (folderProblem != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    icon = R.drawable.ic_folder,
                    onClick = { folderPicker.launch(null) },
                ) { TextButton(onClick = { folderPicker.launch(null) }) { Text("Change") } }
                if (prefs.folderUri != null) {
                    Divider()
                    ListRow("Use ${OutputFolder.DEFAULT_LABEL}", icon = R.drawable.ic_replay, onClick = viewModel::resetFolder)
                }
                // Phase 7.3: every connected account has its own destination folder,
                // changed for that account only (the default account does not change;
                // jobs already created keep the folder they were created with).
                drive.accounts.accounts.forEach { account ->
                    val multiple = drive.accounts.accounts.size > 1
                    Divider()
                    ListRow(
                        if (multiple) "Drive folder · ${account.email}" else "Google Drive folder",
                        subtitle = account.folderName ?: "My Drive/Lectra",
                        icon = R.drawable.ic_cloud,
                        enabled = !drive.busy,
                        onClick = { driveActions.chooseFolder(account.email) },
                    ) { TextButton(onClick = { driveActions.chooseFolder(account.email) }, enabled = !drive.busy) { Text("Change") } }
                    if (account.folderId != null) {
                        Divider()
                        ListRow(
                            if (multiple) "Use My Drive/Lectra for ${account.email}" else "Use My Drive/Lectra",
                            icon = R.drawable.ic_replay,
                            onClick = { driveActions.useDefaultFolder(account.email) },
                        )
                    }
                }
                Divider()
                ListRow("Free space", subtitle = MediaFormatting.bytes(state.freeBytes), icon = R.drawable.ic_info)
                Divider()
                ListRow(
                    "Temporary files",
                    subtitle = "${MediaFormatting.bytes(state.temporaryBytes)} · resumable jobs are kept",
                    icon = R.drawable.ic_description,
                ) { TextButton(onClick = viewModel::clearTemporaryFiles, enabled = state.temporaryBytes > 0) { Text("Clear") } }
            }

            SectionHeader("Processing")
            RowGroup {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Default destination", style = MaterialTheme.typography.bodyLarge)
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        val options = listOf(StorageDestination.PHONE to "Phone", StorageDestination.GOOGLE_DRIVE to "Drive", StorageDestination.PHONE_AND_DRIVE to "Both")
                        options.forEachIndexed { index, (destination, label) ->
                            SegmentedButton(
                                selected = prefs.destination == destination,
                                onClick = { viewModel.setDestination(destination) },
                                shape = SegmentedButtonDefaults.itemShape(index, options.size),
                            ) { Text(label) }
                        }
                    }
                    if (prefs.destination.usesGoogleDrive && drive.accounts.accounts.isEmpty()) {
                        Text("Connect a Google account to use Drive.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                }
                Divider()
                SwitchRow("Wi-Fi only for downloads and uploads", null, prefs.wifiOnly, onChange = viewModel::setWifiOnly)
                Divider()
                SwitchRow("Process while charging only", null, prefs.chargingOnly, onChange = viewModel::setChargingOnly)
                Divider()
                SwitchRow(
                    "Delete phone copy after upload",
                    "Google Drive only, once Drive confirms the file. Phone + Google Drive always keeps it.",
                    prefs.deleteAfterUpload,
                    onChange = viewModel::setDeleteAfterUpload,
                )
            }

            SectionHeader("Notifications")
            RowGroup {
                SwitchRow("Sound when a job finishes", null, prefs.notificationSound, onChange = viewModel::setNotificationSound)
                Divider()
                ListRow("System notification settings", icon = R.drawable.ic_notifications, onClick = {
                    context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                })
            }

            SectionHeader("Appearance")
            RowGroup {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Theme", style = MaterialTheme.typography.bodyLarge)
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        ThemeMode.entries.forEachIndexed { index, mode ->
                            SegmentedButton(
                                selected = prefs.theme == mode,
                                onClick = { viewModel.setTheme(mode) },
                                shape = SegmentedButtonDefaults.itemShape(index, ThemeMode.entries.size),
                            ) {
                                Text(
                                    when (mode) {
                                        ThemeMode.SYSTEM -> "System"
                                        ThemeMode.LIGHT -> "Light"
                                        ThemeMode.DARK -> "Dark"
                                    },
                                )
                            }
                        }
                    }
                }
            }

            SectionHeader("About")
            RowGroup {
                ListRow(
                    stringResource(R.string.app_name),
                    subtitle = stringResource(R.string.settings_version, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE),
                    icon = R.drawable.ic_info,
                )
                Divider()
                ListRow("Privacy", subtitle = stringResource(R.string.settings_privacy_value), icon = R.drawable.ic_info)
                Divider()
                ResponsibleUseRow()
            }
            Spacer(Modifier.size(8.dp))
        }
    }
}

@Composable
private fun Divider() = HorizontalDivider(Modifier.padding(start = 56.dp))

private fun sessionText(state: BlackboardSessionState) = when (state) {
    BlackboardSessionState.SAVED -> "Session saved"
    BlackboardSessionState.CHECKING -> "Checking…"
    BlackboardSessionState.AUTHENTICATING -> "Signing in…"
    BlackboardSessionState.CONNECTED -> "Connected"
    BlackboardSessionState.EXPIRED -> "Session expired"
    BlackboardSessionState.ERROR -> "Could not be reached"
    BlackboardSessionState.NOT_CHECKED, BlackboardSessionState.SIGNED_OUT -> "Not connected"
}

/**
 * Phase 7.6: the student's confirmations for the institution's personal-use
 * route, with a way to withdraw them (queued jobs of that route then stop
 * before downloading). Shown only for an institution that has such a policy.
 */
@Composable
private fun PersonalUseSection() {
    val context = LocalContext.current
    val policy = remember { com.lectra.app.acquisition.InstitutionPolicies.forLearnHost(com.lectra.app.web.LectureLinks.BLACKBOARD_HOST) } ?: return
    val changes by com.lectra.app.acquisition.PersonalUseStore.changes.collectAsStateWithLifecycle()
    var summary by remember { mutableStateOf<Pair<Long?, Int>?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(changes) {
        summary = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            com.lectra.app.acquisition.PersonalUseStore.acceptedAt(context, policy) to
                com.lectra.app.acquisition.PersonalUseStore.confirmedModuleCount(context, policy)
        }
    }
    val (acceptedAt, modules) = summary ?: return
    SectionHeader("Personal revision")
    RowGroup {
        ListRow(
            "${policy.institutionName} recordings",
            subtitle = if (acceptedAt == null && modules == 0) {
                "Downloads allowed by ${policy.institutionName} for personal revision. You confirm in New lecture, once."
            } else {
                listOfNotNull(
                    acceptedAt?.let { "Personal-use conditions accepted on " + java.text.DateFormat.getDateInstance().format(java.util.Date(it)) },
                    "$modules module${if (modules == 1) "" else "s"} confirmed",
                ).joinToString(" · ")
            },
            icon = R.drawable.ic_school,
        ) {
            if (acceptedAt != null || modules > 0) {
                TextButton(onClick = {
                    scope.launch(kotlinx.coroutines.Dispatchers.IO) { com.lectra.app.acquisition.PersonalUseStore.withdraw(context, policy) }
                }) { Text("Withdraw") }
            }
        }
    }
}

/** About › Responsible Use Agreement: the accepted text, version and date. */
@Composable
private fun ResponsibleUseRow() {
    val context = LocalContext.current
    val store = remember { com.lectra.app.settings.ResponsibleUseStore(context) }
    val acceptance by store.acceptance.collectAsStateWithLifecycle(initialValue = null)
    var open by remember { mutableStateOf(false) }
    ListRow(
        com.lectra.app.settings.ResponsibleUseAgreement.TITLE,
        subtitle = acceptance?.let { "Accepted on " + java.text.DateFormat.getDateInstance().format(java.util.Date(it.acceptedAt)) } ?: "Not accepted",
        icon = R.drawable.ic_info,
        onClick = { open = true },
    )
    if (open) ResponsibleUseDialog(acceptance) { open = false }
}
