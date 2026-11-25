package com.lectra.app.ui.main

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.lectra.app.R
import com.lectra.app.model.OutputType
import com.lectra.app.model.ProcessingMode
import com.lectra.app.model.StorageDestination
import com.lectra.app.ui.components.NotImplementedBadge
import com.lectra.app.ui.components.SectionCard
import com.lectra.app.web.BlackboardSessionState
import com.lectra.app.web.LectureLinks

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    state: MainUiState,
    sessionState: BlackboardSessionState,
    onUrlChange: (String) -> Unit,
    onDetectLecture: () -> Unit,
    onModeSelected: (ProcessingMode) -> Unit,
    onOutputToggled: (OutputType) -> Unit,
    onDestinationSelected: (StorageDestination) -> Unit,
    onConnectBlackboard: () -> Unit,
    onBrowseCourses: () -> Unit,
    onOpenMyCourses: () -> Unit,
    onDisconnectBlackboard: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenLocalMedia: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.titleLarge,
                        )
                        Text(
                            text = stringResource(R.string.tagline),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                actions = {
                    IconButton(onClick = onOpenSettings) {
                        Icon(
                            painter = painterResource(R.drawable.ic_settings),
                            contentDescription = stringResource(R.string.settings),
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(PaddingValues(horizontal = 16.dp, vertical = 8.dp)),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            BlackboardSection(
                sessionState = sessionState,
                onConnect = onConnectBlackboard,
                onBrowseCourses = onBrowseCourses,
                onOpenMyCourses = onOpenMyCourses,
                onDisconnect = onDisconnectBlackboard,
            )
            LectureSection(state, onUrlChange, onDetectLecture, onOpenLocalMedia)
            ModeSection(state.mode, onModeSelected)
            OutputsSection(state, onOutputToggled)
            DestinationSection(state.destination, onDestinationSelected)
            GoogleAccountSection(state.destination)
            StatusSection(state)
            Spacer(Modifier.size(8.dp))
        }
    }
}

@Composable
private fun BlackboardSection(
    sessionState: BlackboardSessionState,
    onConnect: () -> Unit,
    onBrowseCourses: () -> Unit,
    onOpenMyCourses: () -> Unit,
    onDisconnect: () -> Unit,
) {
    SectionCard(title = stringResource(R.string.section_blackboard)) {
        Text(
            text = when (sessionState) {
                BlackboardSessionState.NOT_CHECKED -> stringResource(R.string.blackboard_status_not_checked)
                BlackboardSessionState.CHECKING -> stringResource(R.string.blackboard_status_checking)
                BlackboardSessionState.AUTHENTICATING -> stringResource(R.string.blackboard_status_authenticating)
                BlackboardSessionState.CONNECTED -> stringResource(R.string.blackboard_status_connected)
                BlackboardSessionState.EXPIRED -> stringResource(R.string.blackboard_status_expired)
                BlackboardSessionState.SIGNED_OUT -> stringResource(R.string.blackboard_status_signed_out)
                BlackboardSessionState.ERROR -> stringResource(R.string.blackboard_status_error)
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(onClick = onConnect, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.connect_blackboard))
        }
        OutlinedButton(onClick = onBrowseCourses, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.browse_courses))
        }
        Button(onClick = onOpenMyCourses, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.my_courses))
        }
        if (sessionState != BlackboardSessionState.NOT_CHECKED &&
            sessionState != BlackboardSessionState.SIGNED_OUT
        ) {
            OutlinedButton(onClick = onDisconnect, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.disconnect_blackboard))
            }
        }
    }
}

@Composable
private fun LectureSection(
    state: MainUiState,
    onUrlChange: (String) -> Unit,
    onDetectLecture: () -> Unit,
    onOpenLocalMedia: () -> Unit,
) {
    val focusManager = LocalFocusManager.current
    val detect = {
        focusManager.clearFocus()
        onDetectLecture()
    }
    SectionCard(title = stringResource(R.string.section_lecture)) {
        state.selectedRecording?.let { recording ->
            Text(recording.title, style = MaterialTheme.typography.titleMedium)
            Text(
                text = "${recording.courseName} · ${recording.date} · ${recording.duration}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        OutlinedTextField(
            value = state.urlInput,
            onValueChange = onUrlChange,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.url_label)) },
            placeholder = { Text(stringResource(R.string.url_placeholder)) },
            singleLine = true,
            isError = state.urlProblem != null,
            supportingText = {
                Text(
                    text = when {
                        state.urlProblem != null -> urlProblemText(state.urlProblem)
                        state.linkNotice == LinkNotice.ACCESS_TOKEN_REMOVED ->
                            stringResource(R.string.url_access_token_removed)
                        state.linkNotice == LinkNotice.SHARED_LINK_RECEIVED ->
                            stringResource(R.string.url_received_from_share)
                        state.linkNotice == LinkNotice.SHARED_TEXT_WITHOUT_LINK ->
                            stringResource(R.string.url_share_without_link)
                        else -> stringResource(R.string.url_helper)
                    },
                )
            },
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Uri,
                imeAction = ImeAction.Go,
                autoCorrectEnabled = false,
            ),
            keyboardActions = KeyboardActions(onGo = { if (state.canDetect) detect() }),
        )
        Button(
            onClick = detect,
            enabled = state.canDetect,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.detect_lecture))
        }
        OutlinedButton(onClick = onOpenLocalMedia, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.process_local_media))
        }
    }
}

@Composable
private fun urlProblemText(problem: LectureLinks.Problem): String = when (problem) {
    LectureLinks.Problem.EMPTY -> stringResource(R.string.url_error_empty)
    LectureLinks.Problem.TOO_LONG -> stringResource(R.string.url_error_too_long)
    LectureLinks.Problem.MALFORMED -> stringResource(R.string.url_error_malformed)
    LectureLinks.Problem.NOT_HTTPS -> stringResource(R.string.url_error_not_https)
    LectureLinks.Problem.WRONG_HOST -> stringResource(
        R.string.url_error_wrong_host,
        LectureLinks.BLACKBOARD_HOST,
        LectureLinks.COLLABORATE_HOST,
    )
    LectureLinks.Problem.HAS_CREDENTIALS -> stringResource(R.string.url_error_credentials)
    LectureLinks.Problem.CUSTOM_PORT -> stringResource(R.string.url_error_port)
    LectureLinks.Problem.UNSUPPORTED_COLLABORATE_LINK ->
        stringResource(R.string.url_error_collaborate_format)
}

@Composable
private fun ModeSection(selected: ProcessingMode, onModeSelected: (ProcessingMode) -> Unit) {
    SectionCard(title = stringResource(R.string.section_mode)) {
        Column(Modifier.selectableGroup()) {
            ModeRow(
                title = stringResource(R.string.mode_quick_study),
                description = stringResource(R.string.mode_quick_study_desc),
                selected = selected == ProcessingMode.QUICK_STUDY,
                onClick = { onModeSelected(ProcessingMode.QUICK_STUDY) },
            )
            ModeRow(
                title = stringResource(R.string.mode_full_archive),
                description = stringResource(R.string.mode_full_archive_desc),
                selected = selected == ProcessingMode.FULL_ARCHIVE,
                onClick = { onModeSelected(ProcessingMode.FULL_ARCHIVE) },
            )
            ModeRow(
                title = stringResource(R.string.mode_custom),
                description = stringResource(R.string.mode_custom_desc),
                selected = selected == ProcessingMode.CUSTOM,
                onClick = { onModeSelected(ProcessingMode.CUSTOM) },
            )
        }
    }
}

@Composable
private fun ModeRow(title: String, description: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, onClick = onClick, role = Role.RadioButton)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Column(Modifier.padding(start = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun OutputsSection(state: MainUiState, onOutputToggled: (OutputType) -> Unit) {
    val outputs = state.outputs
    SectionCard(title = stringResource(R.string.section_outputs)) {
        Column {
            OutputRow(stringResource(R.string.output_video), outputs.video, state.outputsEditable) {
                onOutputToggled(OutputType.VIDEO)
            }
            OutputRow(stringResource(R.string.output_audio), outputs.audio, state.outputsEditable) {
                onOutputToggled(OutputType.AUDIO)
            }
            OutputRow(stringResource(R.string.output_transcript), outputs.transcript, state.outputsEditable) {
                onOutputToggled(OutputType.TRANSCRIPT)
            }
        }
        when {
            !state.outputsEditable -> HintText(stringResource(R.string.outputs_locked_hint))
            outputs.isEmpty -> Text(
                text = stringResource(R.string.outputs_empty_error),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
private fun OutputRow(label: String, checked: Boolean, enabled: Boolean, onToggle: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = { onToggle() })
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null, enabled = enabled)
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = if (enabled) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.padding(start = 12.dp),
        )
    }
}

@Composable
private fun DestinationSection(
    selected: StorageDestination,
    onDestinationSelected: (StorageDestination) -> Unit,
) {
    val options = listOf(
        StorageDestination.PHONE to R.string.destination_phone,
        StorageDestination.GOOGLE_DRIVE to R.string.destination_drive,
        StorageDestination.PHONE_AND_DRIVE to R.string.destination_both,
    )
    SectionCard(title = stringResource(R.string.section_destination)) {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            options.forEachIndexed { index, (destination, label) ->
                SegmentedButton(
                    selected = selected == destination,
                    onClick = { onDestinationSelected(destination) },
                    shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                ) {
                    Text(stringResource(label))
                }
            }
        }
        HintText(
            stringResource(
                when (selected) {
                    StorageDestination.PHONE -> R.string.destination_phone_desc
                    StorageDestination.GOOGLE_DRIVE -> R.string.destination_drive_desc
                    StorageDestination.PHONE_AND_DRIVE -> R.string.destination_both_desc
                },
            ),
        )
    }
}

@Composable
private fun GoogleAccountSection(destination: StorageDestination) {
    SectionCard(title = stringResource(R.string.section_google_account)) {
        NotImplementedBadge(phase = 6)
        Text(
            text = stringResource(R.string.google_account_none),
            style = MaterialTheme.typography.bodyMedium,
        )
        if (destination.usesGoogleDrive) {
            HintText(stringResource(R.string.google_account_required_hint))
        }
        OutlinedButton(onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.google_account_connect))
        }
    }
}

@Composable
private fun StatusSection(state: MainUiState) {
    SectionCard(title = stringResource(R.string.section_status)) {
        Text(
            text = stringResource(
                when (state.status) {
                    StatusMessage.IDLE -> R.string.status_idle
                    StatusMessage.BLACKBOARD_LINK_VALID -> R.string.status_blackboard_link_valid
                    StatusMessage.COLLABORATE_RECORDING_RECOGNISED ->
                        R.string.status_collaborate_recording_recognised
                },
            ),
            style = MaterialTheme.typography.bodyMedium,
        )
        if (state.status != StatusMessage.IDLE) {
            NotImplementedBadge(phase = 3)
        }
        Button(
            onClick = {},
            enabled = state.canStartProcessing,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.start_processing))
        }
        HintText(stringResource(R.string.start_processing_unavailable))
    }
}

@Composable
private fun HintText(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
