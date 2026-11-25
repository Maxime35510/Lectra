package com.lectra.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.lectra.app.BuildConfig
import com.lectra.app.R
import com.lectra.app.ui.components.NotImplementedBadge
import com.lectra.app.ui.components.SectionCard

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            painter = painterResource(R.drawable.ic_arrow_back),
                            contentDescription = stringResource(R.string.back),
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
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SectionCard(title = stringResource(R.string.settings_about)) {
                Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge)
                Text(stringResource(R.string.tagline), style = MaterialTheme.typography.bodyMedium)
                Value(stringResource(R.string.settings_version, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE))
            }

            SectionCard(title = stringResource(R.string.settings_storage)) {
                Item(
                    stringResource(R.string.settings_phone_folder),
                    stringResource(R.string.settings_phone_folder_value),
                )
                Item(
                    stringResource(R.string.settings_drive_folder),
                    stringResource(R.string.settings_drive_folder_value),
                )
            }

            SectionCard(title = stringResource(R.string.settings_features)) {
                Item(
                    stringResource(R.string.settings_blackboard_session),
                    stringResource(R.string.settings_feature_available),
                )
                PlannedItem(stringResource(R.string.settings_transcription_model), phase = 5)
                PlannedItem(stringResource(R.string.settings_google_account), phase = 6)
                PlannedItem(stringResource(R.string.settings_saved_preferences), phase = 9)
            }

            SectionCard(title = stringResource(R.string.settings_appearance)) {
                Item(
                    stringResource(R.string.settings_theme),
                    stringResource(R.string.settings_theme_value),
                )
            }

            SectionCard(title = stringResource(R.string.settings_privacy)) {
                Value(stringResource(R.string.settings_privacy_value))
            }
        }
    }
}

@Composable
private fun Item(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.bodyLarge)
        Value(value)
    }
}

@Composable
private fun PlannedItem(label: String, phase: Int) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.bodyLarge)
        NotImplementedBadge(phase = phase)
    }
}

@Composable
private fun Value(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
