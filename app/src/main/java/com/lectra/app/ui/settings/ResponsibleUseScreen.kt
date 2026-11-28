package com.lectra.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.lectra.app.settings.AgreementAcceptance
import com.lectra.app.settings.ResponsibleUseAgreement

/**
 * First launch: the agreement, an unchecked checkbox and "Agree & Continue",
 * disabled until the checkbox is ticked. Nothing else of Lectra is shown
 * before acceptance; Back leaves the app.
 */
@Composable
fun ResponsibleUseScreen(onAccept: () -> Unit) {
    var checked by rememberSaveable { mutableStateOf(false) }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(ResponsibleUseAgreement.TITLE, style = MaterialTheme.typography.headlineSmall)
                AgreementText()
            }
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    Modifier.fillMaxWidth().toggleable(value = checked, role = Role.Checkbox, onValueChange = { checked = it }),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = checked, onCheckedChange = null, modifier = Modifier.padding(12.dp))
                    Text(ResponsibleUseAgreement.CHECKBOX, style = MaterialTheme.typography.bodyMedium)
                }
                Button(onClick = onAccept, enabled = checked, modifier = Modifier.fillMaxWidth().height(56.dp)) {
                    Text(ResponsibleUseAgreement.BUTTON, style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }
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
