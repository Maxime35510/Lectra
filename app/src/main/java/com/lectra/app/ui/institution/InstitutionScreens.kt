package com.lectra.app.ui.institution

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.lectra.app.R
import com.lectra.app.institution.Institution
import com.lectra.app.institution.InstitutionActions
import com.lectra.app.institution.InstitutionRegistry
import com.lectra.app.institution.InstitutionTexts
import com.lectra.app.institution.KnownInstitutions
import com.lectra.app.ui.components.ListRow
import com.lectra.app.ui.components.RowGroup
import com.lectra.app.ui.components.SectionHeader
import com.lectra.app.web.BlackboardSessionState
import com.lectra.app.web.WebSessions
import kotlinx.coroutines.launch

/**
 * First launch (and after the active institution was removed): choose the
 * institution. "PSB Academy — Tested institution" or "Other institution"
 * (name and Blackboard address); institutions already remembered on the phone
 * are listed too. Sign-in happens afterwards, on the institution's own page.
 */
@Composable
fun InstitutionChoiceScreen(registry: InstitutionRegistry) {
    val context = LocalContext.current
    val actions = remember { InstitutionActions(context) }
    val scope = rememberCoroutineScope()
    var other by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }

    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text("Choose your institution", style = MaterialTheme.typography.headlineMedium)
            Text(
                "Lectra works with your institution's own Blackboard. You sign in on its official page.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!other) {
                RowGroup {
                    val psb = KnownInstitutions.PSB_ACADEMY
                    if (registry.find(psb.id) == null) {
                        ListRow(
                            psb.name,
                            subtitle = InstitutionTexts.TESTED,
                            icon = R.drawable.ic_school,
                            enabled = !busy,
                            onClick = {
                                busy = true
                                scope.launch { actions.addKnown(psb); busy = false }
                            },
                        )
                        HorizontalDivider(Modifier.padding(start = 56.dp))
                    }
                    registry.institutions.forEach { institution ->
                        ListRow(
                            institution.name,
                            subtitle = statusText(institution) + " · " + institution.learnHost,
                            icon = R.drawable.ic_school,
                            enabled = !busy,
                            onClick = {
                                busy = true
                                scope.launch { actions.activate(institution.id); busy = false }
                            },
                        )
                        HorizontalDivider(Modifier.padding(start = 56.dp))
                    }
                    ListRow(
                        "Other institution",
                        subtitle = "Enter its name and Blackboard address",
                        icon = R.drawable.ic_add,
                        enabled = !busy,
                        onClick = { other = true },
                    )
                }
            } else {
                InstitutionForm(
                    confirmLabel = "Continue",
                    busy = busy,
                    problem = problem,
                    onSubmit = { name, url ->
                        busy = true
                        problem = null
                        scope.launch {
                            when (val outcome = actions.addOther(name, url)) {
                                is InstitutionActions.Outcome.Problem -> problem = outcome.message
                                is InstitutionActions.Outcome.Done -> Unit
                            }
                            busy = false
                        }
                    },
                    onCancel = { other = false; problem = null },
                )
            }
            Text(
                InstitutionTexts.CHANGE_LATER,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Name and Blackboard address of an institution (add or edit). */
@Composable
fun InstitutionForm(
    confirmLabel: String,
    busy: Boolean,
    problem: String?,
    onSubmit: (name: String, url: String) -> Unit,
    onCancel: () -> Unit,
    initialName: String = "",
    initialUrl: String = "",
    urlEditable: Boolean = true,
) {
    var name by rememberSaveable { mutableStateOf(initialName) }
    var url by rememberSaveable { mutableStateOf(initialUrl) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(
            value = name,
            onValueChange = { name = it.take(120) },
            label = { Text("Institution name") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
        )
        OutlinedTextField(
            value = url,
            onValueChange = { url = it.take(600) },
            label = { Text("Blackboard URL") },
            placeholder = { Text(InstitutionTexts.URL_EXAMPLE) },
            singleLine = true,
            enabled = urlEditable,
            modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done, autoCorrectEnabled = false),
            supportingText = {
                Text(
                    if (urlEditable) "${InstitutionTexts.URL_HELP}\nExample: ${InstitutionTexts.URL_EXAMPLE}"
                    else "The address of a tested institution cannot be changed.",
                )
            },
        )
        problem?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { onSubmit(name, url) }, enabled = !busy && name.isNotBlank() && url.isNotBlank()) { Text(confirmLabel) }
            TextButton(onClick = onCancel, enabled = !busy) { Text("Cancel") }
        }
    }
}

private fun statusText(institution: Institution) = if (institution.tested) InstitutionTexts.TESTED else InstitutionTexts.NOT_TESTED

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
 * Settings › Institution: the active institution and its Blackboard session
 * (Connect, Reconnect, Disconnect), the other remembered institutions (Change
 * institution), and Add, Edit and Remove. One institution is active at a time.
 */
@Composable
fun InstitutionSection(
    registry: InstitutionRegistry,
    sessionState: BlackboardSessionState,
    /** Opens the active institution's sign-in page in Lectra's browser. */
    onConnect: () -> Unit,
    /** The active institution was signed out (its session state becomes "Not connected"). */
    onSignedOut: () -> Unit,
) {
    val context = LocalContext.current
    val actions = remember { InstitutionActions(context) }
    val scope = rememberCoroutineScope()
    val active = registry.active
    var dialog by remember { mutableStateOf<InstitutionDialog?>(null) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val shared = remember { WebSessions.mode() == WebSessions.Mode.SHARED }

    SectionHeader("Institution")
    RowGroup {
        if (active != null) {
            val signedIn = sessionState == BlackboardSessionState.CONNECTED || sessionState == BlackboardSessionState.SAVED
            ListRow(
                active.name,
                subtitle = "${statusText(active)} · ${active.learnHost}\nBlackboard: ${sessionText(sessionState)}",
                icon = R.drawable.ic_school,
            ) {
                when {
                    signedIn -> TextButton(onClick = { dialog = InstitutionDialog.Disconnect(active) }) { Text("Disconnect") }
                    sessionState == BlackboardSessionState.EXPIRED || sessionState == BlackboardSessionState.ERROR ->
                        TextButton(onClick = onConnect) { Text("Reconnect") }
                    else -> TextButton(onClick = onConnect) { Text("Connect") }
                }
            }
            HorizontalDivider(Modifier.padding(start = 56.dp))
            ListRow("Edit institution", subtitle = "Name and Blackboard address", icon = R.drawable.ic_settings, onClick = {
                problem = null
                dialog = InstitutionDialog.Edit(active)
            })
        }
        registry.institutions.filter { it.id != active?.id }.forEach { other ->
            HorizontalDivider(Modifier.padding(start = 56.dp))
            ListRow(
                other.name,
                subtitle = "${statusText(other)} · ${other.learnHost}\nTap to change institution",
                icon = R.drawable.ic_school,
                enabled = !busy,
                onClick = { dialog = InstitutionDialog.Switch(other) },
            ) { TextButton(onClick = { dialog = InstitutionDialog.Remove(other) }, enabled = !busy) { Text("Remove") } }
        }
        HorizontalDivider(Modifier.padding(start = 56.dp))
        ListRow("Add institution", subtitle = "Another Blackboard institution, kept with its own session", icon = R.drawable.ic_add, onClick = {
            problem = null
            dialog = InstitutionDialog.Add
        })
        if (active != null) {
            HorizontalDivider(Modifier.padding(start = 56.dp))
            ListRow("Remove ${active.name}", icon = R.drawable.ic_close, enabled = !busy, onClick = { dialog = InstitutionDialog.Remove(active) })
        }
    }
    Text(
        if (shared) {
            "This phone's WebView keeps one Blackboard session at a time: changing institution signs you out of the previous one."
        } else {
            "Each institution keeps its own Blackboard session, cookies and course list. Your files, transcripts, history, " +
                "Google accounts and preferences are kept when you change institution."
        },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 4.dp),
    )

    when (val d = dialog) {
        null -> Unit
        InstitutionDialog.Add -> FormDialog(
            title = "Add institution",
            confirmLabel = "Add",
            busy = busy,
            problem = problem,
            onSubmit = { name, url ->
                busy = true
                scope.launch {
                    when (val outcome = actions.addOther(name, url, activate = false)) {
                        is InstitutionActions.Outcome.Problem -> problem = outcome.message
                        is InstitutionActions.Outcome.Done -> dialog = InstitutionDialog.Switch(outcome.institution)
                    }
                    busy = false
                }
            },
            onDismiss = { dialog = null },
            footer = {
                if (registry.find(KnownInstitutions.PSB_ACADEMY_ID) == null) {
                    TextButton(onClick = {
                        busy = true
                        scope.launch {
                            val outcome = actions.addKnown(KnownInstitutions.PSB_ACADEMY, activate = false)
                            dialog = (outcome as? InstitutionActions.Outcome.Done)?.let { InstitutionDialog.Switch(it.institution) }
                            busy = false
                        }
                    }, enabled = !busy) { Text("Add ${KnownInstitutions.PSB_ACADEMY.name} — ${InstitutionTexts.TESTED}") }
                }
            },
        )
        is InstitutionDialog.Edit -> FormDialog(
            title = "Edit institution",
            confirmLabel = "Save",
            busy = busy,
            problem = problem,
            initialName = d.institution.name,
            initialUrl = d.institution.homeUrl,
            urlEditable = d.institution.knownProfile == null,
            onSubmit = { name, url ->
                busy = true
                scope.launch {
                    val newUrl = url.takeIf { d.institution.knownProfile == null }
                    when (val outcome = actions.edit(d.institution.id, name, newUrl)) {
                        is InstitutionActions.Outcome.Problem -> problem = outcome.message
                        is InstitutionActions.Outcome.Done -> {
                            if (outcome.institution.learnHost != d.institution.learnHost && outcome.institution.id == active?.id) onSignedOut()
                            dialog = null
                        }
                    }
                    busy = false
                }
            },
            onDismiss = { dialog = null },
            footer = {
                val approved = d.institution.signInHosts - com.lectra.app.institution.SignInHosts.MICROSOFT
                if (d.institution.knownProfile == null && approved.isNotEmpty()) {
                    Text(
                        "Sign-in pages you allowed: ${approved.sorted().joinToString(", ")}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    TextButton(onClick = {
                        scope.launch { actions.resetSignInHosts(d.institution); dialog = null }
                    }) { Text("Forget allowed sign-in pages") }
                }
                Text(
                    "Changing the address signs you out of this institution and clears its course list. Files and history are kept.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
        )
        is InstitutionDialog.Switch -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("Use ${d.institution.name}?") },
            text = {
                Text(
                    buildString {
                        append("Home, Courses and new downloads will use ${d.institution.name}. ")
                        if (!d.institution.tested) append("This institution has not been tested with Lectra yet. ")
                        if (shared && active != null) append("You will be signed out of ${active.name} on this phone. ")
                        append("Your files, transcripts, history and Google accounts are kept.")
                    },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    busy = true
                    scope.launch {
                        actions.activate(d.institution.id)
                        busy = false
                        dialog = null
                    }
                }, enabled = !busy) { Text("Use ${d.institution.name}") }
            },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text("Not now") } },
        )
        is InstitutionDialog.Disconnect -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("Disconnect ${d.institution.name}?") },
            text = { Text("You will need to sign in again to browse your courses. Your files and history are kept.") },
            confirmButton = {
                TextButton(onClick = {
                    dialog = null
                    scope.launch {
                        actions.disconnect(d.institution)
                        if (d.institution.id == active?.id) onSignedOut()
                    }
                }) { Text("Disconnect") }
            },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancel") } },
        )
        is InstitutionDialog.Remove -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("Remove ${d.institution.name}?") },
            text = {
                Text(
                    "Lectra forgets this institution's Blackboard session, its course list and its personal-revision confirmations. " +
                        "Your downloaded files, transcripts, history, Google accounts and preferences are kept.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    busy = true
                    scope.launch {
                        actions.remove(d.institution)
                        if (d.institution.id == active?.id) onSignedOut()
                        busy = false
                        dialog = null
                    }
                }, enabled = !busy) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancel") } },
        )
    }
}

private sealed interface InstitutionDialog {
    data object Add : InstitutionDialog
    data class Edit(val institution: Institution) : InstitutionDialog
    data class Switch(val institution: Institution) : InstitutionDialog
    data class Disconnect(val institution: Institution) : InstitutionDialog
    data class Remove(val institution: Institution) : InstitutionDialog
}

@Composable
private fun FormDialog(
    title: String,
    confirmLabel: String,
    busy: Boolean,
    problem: String?,
    onSubmit: (String, String) -> Unit,
    onDismiss: () -> Unit,
    initialName: String = "",
    initialUrl: String = "",
    urlEditable: Boolean = true,
    footer: @Composable () -> Unit = {},
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                InstitutionForm(
                    confirmLabel = confirmLabel,
                    busy = busy,
                    problem = problem,
                    onSubmit = onSubmit,
                    onCancel = onDismiss,
                    initialName = initialName,
                    initialUrl = initialUrl,
                    urlEditable = urlEditable,
                )
                footer()
                Spacer(Modifier.height(4.dp))
            }
        },
        confirmButton = {},
        shape = RoundedCornerShape(24.dp),
    )
}
