package com.lectra.app.ui.drive

import android.app.Application
import android.app.PendingIntent
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.lectra.app.drive.AuthOutcome
import com.lectra.app.drive.DriveAccounts
import com.lectra.app.drive.DriveAccountsStore
import com.lectra.app.drive.DriveApi
import com.lectra.app.drive.DriveAuth
import com.lectra.app.drive.DriveEnvironment
import com.lectra.app.drive.DriveUploader
import com.lectra.app.drive.DriveNames
import com.lectra.app.work.JobQueue
import com.lectra.app.work.JobRecord
import com.lectra.app.work.JobRepository
import com.lectra.app.work.JobStatus
import com.lectra.app.work.ProcessingService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class DriveUiState(
    val accounts: DriveAccounts = DriveAccounts(),
    val busy: Boolean = false,
    val message: String? = null,
    /** Debug test mode only: Google is replaced by a simulated Drive (never in release). */
    val simulated: Boolean = false,
)

/**
 * Google Drive accounts: connect (Google's account chooser), switch the active
 * account (never revokes the others), choose a folder with Google's Drive
 * Picker, reconnect after an expired grant, disconnect (revoke). Screens
 * launch Google's own UI with the PendingIntent this returns.
 */
class DriveViewModel(application: Application) : AndroidViewModel(application) {
    private val _state = MutableStateFlow(DriveUiState())
    val state: StateFlow<DriveUiState> = _state.asStateFlow()

    private sealed interface Pending {
        data object Connect : Pending
        data class PickFolder(val email: String) : Pending
        data class Reconnect(val email: String, val jobId: String?) : Pending
    }

    private var pending: Pending? = null

    init {
        _state.update { it.copy(simulated = DriveEnvironment.simulated(application) != null) }
        viewModelScope.launch {
            DriveAccountsStore.get(application).state.collect { accounts -> _state.update { it.copy(accounts = accounts) } }
        }
    }

    private suspend fun store() = DriveAccountsStore.get(getApplication())

    fun dismissMessage() = _state.update { it.copy(message = null) }

    /** Debug test mode only (never in release): Google is replaced by a simulated Drive. */
    val simulated: Boolean get() = DriveEnvironment.simulated(getApplication()) != null

    /** "Connect Google Drive" or "Add account". */
    fun connect(launch: (PendingIntent) -> Unit) = start(Pending.Connect, launch) {
        val sim = DriveEnvironment.simulated(getApplication())
        if (sim != null) {
            // Simulated account chooser: the next fictitious account.
            val email = sim.nextAccount(_state.value.accounts.accounts.map { it.email })
            AuthOutcome.Granted(sim.tokenFor(email), simulatedResult())
        } else {
            DriveAuth.authorize(getApplication(), DriveAuth.connectRequest())
        }
    }

    /** Google's Drive Picker for [email], folders only. */
    fun pickFolder(email: String, launch: (PendingIntent) -> Unit) {
        val sim = DriveEnvironment.simulated(getApplication())
        if (sim != null) {
            viewModelScope.launch {
                runCatching { finishPickedId(email, sim.pickFolder(email)) }
                    .onFailure { e -> _state.update { it.copy(message = "Google Drive could not be reached (${e.javaClass.simpleName}).") } }
            }
            return
        }
        start(Pending.PickFolder(email), launch) { DriveAuth.authorize(getApplication(), DriveAuth.folderPickerRequest(email)) }
    }

    /** After "Authentication required": renews the grant, then retries the job's upload. */
    fun reconnect(job: JobRecord, launch: (PendingIntent) -> Unit) {
        val email = job.googleAccount ?: return
        start(Pending.Reconnect(email, job.id), launch) {
            val sim = DriveEnvironment.simulated(getApplication())
            if (sim != null) {
                runCatching { AuthOutcome.Granted(sim.tokens.token(email), simulatedResult()) }
                    .getOrElse { AuthOutcome.Failed("Simulated Google Drive: the authorization is still expired.") }
            } else {
                DriveAuth.token(getApplication(), email)
            }
        }
    }

    fun setActive(email: String) {
        viewModelScope.launch { store().setActive(email) }
    }

    fun useDefaultFolder(email: String) {
        viewModelScope.launch { store().setFolder(email, null, null) }
    }

    /** Explicit disconnection: Google revokes Lectra's access for this account only. */
    fun disconnect(email: String) {
        viewModelScope.launch {
            _state.update { it.copy(busy = true) }
            val revoked = DriveEnvironment.simulated(getApplication()) != null || DriveAuth.revoke(getApplication(), email)
            store().remove(email)
            _state.update {
                it.copy(
                    busy = false,
                    message = if (revoked) "$email is disconnected." else "$email is removed from Lectra. Google could not confirm the revocation; you can also remove Lectra in your Google Account settings.",
                )
            }
        }
    }

    /** Result of Google's screen launched for the pending action. */
    fun onResult(data: Intent?) {
        val action = pending ?: return
        pending = null
        viewModelScope.launch { handle(action, DriveAuth.fromIntent(getApplication(), data)) }
    }

    fun onCancelled() {
        pending = null
        _state.update { it.copy(busy = false) }
    }

    private fun start(action: Pending, launch: (PendingIntent) -> Unit, request: suspend () -> AuthOutcome) {
        viewModelScope.launch {
            _state.update { it.copy(busy = true, message = null) }
            when (val outcome = request()) {
                is AuthOutcome.NeedsUser -> {
                    pending = action
                    launch(outcome.intent)
                }
                else -> handle(action, outcome)
            }
        }
    }

    private suspend fun handle(action: Pending, outcome: AuthOutcome) {
        try {
            when (outcome) {
                is AuthOutcome.Failed -> _state.update { it.copy(message = outcome.message) }
                is AuthOutcome.NeedsUser -> _state.update { it.copy(message = "Google needs you to try again.") }
                is AuthOutcome.Granted -> when (action) {
                    Pending.Connect -> finishConnect(outcome.accessToken)
                    is Pending.PickFolder -> finishPick(action.email, outcome)
                    is Pending.Reconnect -> finishReconnect(action.jobId)
                }
            }
        } catch (e: Exception) {
            _state.update { it.copy(message = "Google Drive could not be reached (${e.javaClass.simpleName}).") }
        } finally {
            _state.update { it.copy(busy = false) }
        }
    }

    /**
     * Learns which account was chosen from Drive itself: the owner of the
     * "Lectra" folder that Lectra finds or creates (drive.file allows that,
     * no extra scope is needed).
     */
    private suspend fun finishConnect(token: String) {
        val account = DriveUploader.identify(DriveApi(token, DriveEnvironment.transport(getApplication())))
        store().upsert(account, makeActive = true)
        _state.update { it.copy(message = "Connected: ${account.email}. Files go to My Drive/${DriveNames.ROOT}.") }
    }

    private suspend fun finishPick(email: String, outcome: AuthOutcome.Granted) {
        val id = DriveAuth.pickedIds(outcome.result).firstOrNull()
        if (id == null) {
            _state.update { it.copy(message = "No folder was chosen.") }
            return
        }
        finishPickedId(email, id, outcome.accessToken)
    }

    private suspend fun finishPickedId(email: String, id: String, token: String? = null) {
        val access = token ?: DriveEnvironment.tokens(getApplication()).token(email)
        val folder = DriveApi(access, DriveEnvironment.transport(getApplication())).get(id)
        store().setFolder(email, folder.id, folder.name)
        _state.update { it.copy(message = "New lectures for $email go to \"${folder.name}\". Existing jobs keep their folder.") }
    }

    /** Placeholder result for the simulated flows (carries no Google data). */
    private fun simulatedResult() = com.google.android.gms.auth.api.identity.AuthorizationResult(null, null, null, emptyList(), null, null)

    private suspend fun finishReconnect(jobId: String?) {
        val repo = JobRepository.get(getApplication())
        if (jobId != null) {
            val first = (JobQueue.queued(repo.jobs.value).minOfOrNull { it.order } ?: 0) - 1
            repo.update(jobId) { it.copy(status = JobStatus.QUEUED, order = first, message = null) }
            ProcessingService.startQueue(getApplication())
        }
        _state.update { it.copy(message = "Google Drive is connected again.") }
    }
}
