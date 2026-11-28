package com.lectra.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.lectra.app.R
import com.lectra.app.settings.AgreementAcceptance
import com.lectra.app.settings.ResponsibleUseAgreement

/**
 * First launch (Phase 7.8): a short statement, an unchecked checkbox and
 * "Get started", disabled until the checkbox is ticked. Nothing else of Lectra
 * is shown before acceptance; Back leaves the app. The full terms stay one tap
 * away here and in Settings › About.
 */
@Composable
fun ResponsibleUseScreen(onAccept: () -> Unit) {
    var checked by rememberSaveable { mutableStateOf(false) }
    var fullTerms by rememberSaveable { mutableStateOf(false) }
    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 24.dp, vertical = 16.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically)) {
                Icon(
                    painterResource(R.drawable.ic_launcher_foreground),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(72.dp).offset(x = (-12).dp),
                )
                Text(ResponsibleUseAgreement.WELCOME_TITLE, style = MaterialTheme.typography.headlineMedium)
                Text(
                    ResponsibleUseAgreement.WELCOME_TEXT,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(onClick = { fullTerms = true }, contentPadding = PaddingValues(0.dp)) { Text("Read the full terms") }
            }
            Row(
                Modifier.fillMaxWidth().toggleable(value = checked, role = Role.Checkbox, onValueChange = { checked = it }),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = checked, onCheckedChange = null, modifier = Modifier.padding(vertical = 12.dp).padding(end = 12.dp))
                Text(ResponsibleUseAgreement.CHECKBOX, style = MaterialTheme.typography.bodyLarge)
            }
            Spacer(Modifier.height(8.dp))
            Button(onClick = onAccept, enabled = checked, modifier = Modifier.fillMaxWidth().height(56.dp)) {
                Text(ResponsibleUseAgreement.BUTTON, style = MaterialTheme.typography.titleMedium)
            }
            Text(
                ResponsibleUseAgreement.CREDIT,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.outline,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
            )
        }
    }
    if (fullTerms) ResponsibleUseDialog(acceptance = null) { fullTerms = false }
}

@Composable
private fun AgreementText() {
    Text(ResponsibleUseAgreement.INTRO, style = MaterialTheme.typography.bodyLarge)
    ResponsibleUseAgreement.POINTS.forEach { (title, body) ->
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Settings: the agreement as accepted, read-only. */
@Composable
fun ResponsibleUseDialog(acceptance: AgreementAcceptance?, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(ResponsibleUseAgreement.TITLE) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                AgreementText()
                acceptance?.let {
                    Text(
                        "Accepted on ${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(it.acceptedAt))} (version ${it.version}).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Close") } },
    )
}
