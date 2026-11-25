package com.lectra.app.ui.settings

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import com.lectra.app.model.StorageDestination
import com.lectra.app.settings.ThemeMode
import com.lectra.app.storage.OutputFolder
import com.lectra.app.ui.components.HintText
import com.lectra.app.ui.components.NotImplementedBadge
import com.lectra.app.ui.components.SectionCard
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
    LaunchedEffect(Unit) { viewModel.refreshStorage() }

    Scaffold(topBar = { TopAppBar(title = { Text(stringResource(R.string.settings)) }) }) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            state.message?.let { message ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.secondary, modifier = Modifier.weight(1f))
                    IconButton(onClick = viewModel::dismissMessage) { Icon(painterResource(R.drawable.ic_close), "Dismiss") }
                }
            }

            SectionCard(title = "Accounts", icon = R.drawable.ic_school) {
                Text("Blackboard", style = MaterialTheme.typography.titleSmall)
                HintText(sessionText(sessionState))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (sessionState == BlackboardSessionState.CONNECTED || sessionState == BlackboardSessionState.SAVED) {
                        OutlinedButton(onClick = onDisconnectBlackboard) { Text(stringResource(R.string.disconnect_blackboard)) }
                    } else {
                        Button(onClick = onConnectBlackboard) { Text(stringResource(R.string.connect_blackboard)) }
                    }
                }
                Spacer(Modifier.size(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Google Drive", style = MaterialTheme.typography.titleSmall)
                    NotImplementedBadge(phase = 6)
                }
                HintText(
                    "Google accounts will be added and switched here. Lectra will only ask for access to the files it creates " +
                        "(drive.file), never to your whole Drive.",
                )
            }

            SectionCard(title = "Storage", icon = R.drawable.ic_folder) {
                Text("Phone folder", style = MaterialTheme.typography.titleSmall)
                Text(
                    if (prefs.folderUri == null) "${OutputFolder.DEFAULT_LABEL} (default)" else prefs.folderName ?: "Chosen folder",
                    style = MaterialTheme.typography.bodyLarge,
                )
                when (state.folderState) {
                    OutputFolder.State.PERMISSION_LOST -> HintText(
                        "Lectra no longer has access to this folder. Choose it again or use ${OutputFolder.DEFAULT_LABEL}.",
                        MaterialTheme.colorScheme.error,
                    )
                    OutputFolder.State.MISSING -> HintText(
                        "This folder no longer exists. Choose another folder or use ${OutputFolder.DEFAULT_LABEL}.",
                        MaterialTheme.colorScheme.error,
                    )
                    else -> HintText("New jobs save their files here. Jobs already queued keep the folder they were created with.")
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { folderPicker.launch(null) }) { Text("Change folder") }
                    if (prefs.folderUri != null) TextButton(onClick = viewModel::resetFolder) { Text("Use ${OutputFolder.DEFAULT_LABEL}") }
                }
                Spacer(Modifier.size(4.dp))
                Text("Space", style = MaterialTheme.typography.titleSmall)
                HintText("Free on this phone: ${MediaFormatting.bytes(state.freeBytes)}")
                HintText(
                    "Temporary processing files: ${MediaFormatting.bytes(state.temporaryBytes)}. Files of interrupted or queued jobs are kept so they can resume.",
                )
                OutlinedButton(onClick = viewModel::clearTemporaryFiles, enabled = state.temporaryBytes > 0) { Text("Delete temporary files") }
                HintText("Lectra never deletes the files you import.")
            }

            SectionCard(title = "Google Drive folder", icon = R.drawable.ic_cloud) {
                NotImplementedBadge(phase = 6)
                HintText(
                    "Default: My Drive/Lectra, configurable for each Google account with Google's own folder picker.",
                )
            }

            SectionCard(title = "Processing", icon = R.drawable.ic_download) {
                Text("Default destination", style = MaterialTheme.typography.titleSmall)
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    val options = listOf(StorageDestination.PHONE to "Phone", StorageDestination.GOOGLE_DRIVE to "Drive", StorageDestination.PHONE_AND_DRIVE to "Both")
                    options.forEachIndexed { index, (destination, label) ->
                        SegmentedButton(
                            selected = destination == StorageDestination.PHONE,
                            onClick = {},
                            enabled = destination == StorageDestination.PHONE,
                            shape = SegmentedButtonDefaults.itemShape(index, options.size),
                        ) { Text(label) }
                    }
                }
                HintText("Google Drive and Both become available with Google Drive support (Phase 6). Changing this never moves an existing job.")
                SwitchRow(
                    "Wi-Fi only for transfers",
                    "Downloads such as the speech model, and Drive uploads later, wait for Wi-Fi.",
                    prefs.wifiOnly,
                    onChange = viewModel::setWifiOnly,
                )
                SwitchRow(
                    "Process while charging only",
                    "Queued jobs start only when the phone is charging.",
                    prefs.chargingOnly,
                    onChange = viewModel::setChargingOnly,
                )
                SwitchRow(
                    "Delete from phone after a verified upload",
                    "Off until you turn it on. Available with Google Drive (Phase 6).",
                    prefs.deleteAfterUpload,
                    enabled = false,
                    onChange = {},
                )
            }

            SectionCard(title = "Notifications", icon = R.drawable.ic_notification) {
                SwitchRow(
                    "Sound when a job finishes",
                    "Off by default: progress and results are silent.",
                    prefs.notificationSound,
                    onChange = viewModel::setNotificationSound,
                )
                TextButton(onClick = {
                    context.startActivity(
                        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
                    )
                }) { Text("Android notification settings") }
            }

            SectionCard(title = stringResource(R.string.settings_appearance), icon = R.drawable.ic_settings) {
                Text(stringResource(R.string.settings_theme), style = MaterialTheme.typography.titleSmall)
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

            SectionCard(title = stringResource(R.string.settings_about)) {
                Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge)
                Text(stringResource(R.string.tagline), style = MaterialTheme.typography.bodyMedium)
                HintText(stringResource(R.string.settings_version, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE))
                HintText(stringResource(R.string.settings_privacy_value))
            }
            Spacer(Modifier.size(8.dp))
        }
    }
}

private fun sessionText(state: BlackboardSessionState) = when (state) {
    BlackboardSessionState.NOT_CHECKED -> "Not connected."
    BlackboardSessionState.SAVED -> "Session saved on this phone. Checking it…"
    BlackboardSessionState.CHECKING -> "Checking the session…"
    BlackboardSessionState.AUTHENTICATING -> "Signing in…"
    BlackboardSessionState.CONNECTED -> "Connected."
    BlackboardSessionState.EXPIRED -> "The session expired. Connect again."
    BlackboardSessionState.SIGNED_OUT -> "Not connected."
    BlackboardSessionState.ERROR -> "Blackboard could not be reached."
}
