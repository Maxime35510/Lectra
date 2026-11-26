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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lectra.app.BuildConfig
import com.lectra.app.R
import com.lectra.app.media.MediaFormatting
import com.lectra.app.settings.ThemeMode
import com.lectra.app.storage.OutputFolder
import com.lectra.app.ui.components.ComingSoonBadge
import com.lectra.app.ui.components.ListRow
import com.lectra.app.ui.components.RowGroup
import com.lectra.app.ui.components.SectionHeader
import com.lectra.app.ui.components.SwitchRow
import com.lectra.app.web.BlackboardSessionState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    sessionState: BlackboardSessionState,
    onConnectBlackboard: () -> Unit,
    onDisconnectBlackboard: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val prefs = state.preferences
    val context = LocalContext.current
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) viewModel.onFolderPicked(uri)
    }
    var confirmDisconnect by remember { mutableStateOf(false) }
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
            state.message?.let { message ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                    IconButton(onClick = viewModel::dismissMessage) { Icon(painterResource(R.drawable.ic_close), "Dismiss") }
                }
            }

            SectionHeader("Accounts")
            RowGroup {
                ListRow("Blackboard", subtitle = sessionText(sessionState), icon = R.drawable.ic_school) {
                    if (signedIn) TextButton(onClick = { confirmDisconnect = true }) { Text("Disconnect") }
                    else TextButton(onClick = onConnectBlackboard) { Text("Connect") }
                }
                Divider()
                ListRow("Google Drive", subtitle = "Access limited to files Lectra creates", icon = R.drawable.ic_cloud, enabled = false) { ComingSoonBadge() }
            }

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
                Divider()
                ListRow("Google Drive folder", subtitle = "My Drive/Lectra", icon = R.drawable.ic_cloud, enabled = false) { ComingSoonBadge() }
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
                ListRow("Default destination", subtitle = "Phone", icon = R.drawable.ic_download) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Drive", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        ComingSoonBadge()
                    }
                }
                Divider()
                SwitchRow("Wi-Fi only for downloads", null, prefs.wifiOnly, onChange = viewModel::setWifiOnly)
                Divider()
                SwitchRow("Process while charging only", null, prefs.chargingOnly, onChange = viewModel::setChargingOnly)
                Divider()
                SwitchRow("Delete phone copy after upload", "Coming soon", prefs.deleteAfterUpload, enabled = false, onChange = {})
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
