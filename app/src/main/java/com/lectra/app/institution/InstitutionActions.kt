package com.lectra.app.institution

import android.content.Context
import com.lectra.app.acquisition.InstitutionPolicies
import com.lectra.app.acquisition.PersonalUseStore
import com.lectra.app.web.WebSessions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/** Pure rule for switching institutions, unit-tested. */
object InstitutionSwitch {
    /**
     * With a single shared WebView storage, another institution's session must
     * be cleared before [targetId] signs in: sign-in cookies (Microsoft for
     * example) would otherwise be shared between institutions.
     */
    fun clearsSharedSession(mode: WebSessions.Mode, registry: InstitutionRegistry, targetId: String): Boolean =
        mode == WebSessions.Mode.SHARED && registry.sharedSessionOwner != null && registry.sharedSessionOwner != targetId
}

/**
 * The institution actions of Settings and of the first-launch choice. Each one
 * changes the registry and the matching WebView session only; downloaded
 * files, transcripts, the job history, Google accounts and folders and the
 * general preferences are never touched.
 */
class InstitutionActions(context: Context) {
    private val app = context.applicationContext

    sealed interface Outcome {
        data class Done(val institution: Institution) : Outcome
        data class Problem(val message: String) : Outcome
    }

    /** "PSB Academy — Tested institution". */
    suspend fun addKnown(known: KnownInstitution, activate: Boolean = true): Outcome {
        var result: Outcome = Outcome.Problem("${known.name} could not be added.")
        withContext(Dispatchers.IO) {
            InstitutionManager.update(app) { registry ->
                when (val change = registry.addKnown(known, System.currentTimeMillis())) {
                    is InstitutionRegistry.Change.Done -> change.registry.also { result = Outcome.Done(change.institution) }
                    is InstitutionRegistry.Change.AlreadyAdded -> registry.also { result = Outcome.Done(change.existing) }
                    else -> registry
                }
            }
        }
        val done = result
        if (activate && done is Outcome.Done) activate(done.institution.id)
        return done
    }

    /** "Other institution": a name and a Blackboard address, validated here. */
    suspend fun addOther(name: String, url: String, activate: Boolean = true, allowTestDomains: Boolean = false): Outcome {
        val address = when (val v = InstitutionUrl.validate(url, allowTestDomains)) {
            is InstitutionUrl.Result.Valid -> v
            is InstitutionUrl.Result.Invalid -> return Outcome.Problem(InstitutionTexts.urlProblem(v.problem))
        }
        var result: Outcome = Outcome.Problem("This institution could not be added.")
        withContext(Dispatchers.IO) {
            InstitutionManager.update(app) { registry ->
                val id = InstitutionIds.create(java.security.SecureRandom())
                when (val change = registry.addOther(name, address, id, System.currentTimeMillis())) {
                    is InstitutionRegistry.Change.Done -> change.registry.also { result = Outcome.Done(change.institution) }
                    else -> registry.also { result = Outcome.Problem(InstitutionTexts.changeProblem(change)) }
                }
            }
        }
        val done = result
        if (activate && done is Outcome.Done) activate(done.institution.id)
        return done
    }

    /**
     * Renames an institution and, for one the student added, changes its
     * address. A new Learn host is another Blackboard site: that
     * institution's session and course cache are cleared (its files and
     * history are kept).
     */
    suspend fun edit(id: String, name: String, url: String?, allowTestDomains: Boolean = false): Outcome {
        val address = url?.let {
            when (val v = InstitutionUrl.validate(it, allowTestDomains)) {
                is InstitutionUrl.Result.Valid -> v
                is InstitutionUrl.Result.Invalid -> return Outcome.Problem(InstitutionTexts.urlProblem(v.problem))
            }
        }
        var result: Outcome = Outcome.Problem("This institution could not be changed.")
        var before: Institution? = null
        withContext(Dispatchers.IO) {
            InstitutionManager.update(app) { registry ->
                before = registry.find(id)
                when (val change = registry.edit(id, name, address)) {
                    is InstitutionRegistry.Change.Done -> change.registry.also { result = Outcome.Done(change.institution) }
                    else -> registry.also { result = Outcome.Problem(InstitutionTexts.changeProblem(change)) }
                }
            }
        }
        val done = result
        val old = before
        if (done is Outcome.Done && old != null && old.learnHost != done.institution.learnHost) {
            clearSession(old)
            withContext(Dispatchers.IO) { InstitutionManager.deleteInstitutionData(app, id) }
        }
        return done
    }

    /** Makes [id] the active institution (after clearing another institution's shared session when needed). */
    suspend fun activate(id: String) {
        val registry = InstitutionManager.ensureLoaded(app)
        val mode = withContext(Dispatchers.Main) { WebSessions.mode() }
        if (InstitutionSwitch.clearsSharedSession(mode, registry, id)) {
            withContext(Dispatchers.Main) { suspendCancellableCoroutine { c -> WebSessions.clearShared { if (c.isActive) c.resume(Unit) } } }
        }
        withContext(Dispatchers.IO) {
            InstitutionManager.update(app) { r ->
                r.setActive(id).let { if (mode == WebSessions.Mode.SHARED) it.copy(sharedSessionOwner = id) else it }
            }
        }
    }

    /** Disconnect: signs this institution out (its cookies and storage), nothing else. */
    suspend fun disconnect(institution: Institution) = clearSession(institution)

    /**
     * Forgets an institution: its session, its WebView profile, its course
     * cache and its personal-revision confirmations. Jobs and files are kept;
     * a queued job of this institution that still has to download stops with
     * a message when its turn comes.
     */
    suspend fun remove(institution: Institution) {
        clearSession(institution)
        withContext(Dispatchers.IO) {
            InstitutionPolicies.forInstitution(institution)?.let { PersonalUseStore.withdraw(app, it) }
            InstitutionManager.deleteInstitutionData(app, institution.id)
        }
        val profile = withContext(Dispatchers.Main) {
            if (WebSessions.mode() == WebSessions.Mode.PROFILES) WebProfileNames.forInstitution(institution) else null
        }
        val pending = withContext(Dispatchers.Main) {
            profile?.takeIf { it != WebProfileNames.DEFAULT }?.let { WebSessions.deleteProfiles(setOf(it)) } ?: emptySet()
        }
        withContext(Dispatchers.IO) {
            InstitutionManager.update(app) { r -> r.remove(institution.id).let { it.copy(pendingProfileDeletions = it.pendingProfileDeletions + pending) } }
        }
        // Its Notification Center entries go with it; its reminders and checks are planned again (none left).
        com.lectra.app.notifications.Notifier.forgetInstitution(app, institution.id)
        runCatching { com.lectra.app.notifications.ClassReminders.reschedule(app) }
    }

    /** At start, before any WebView: deletes the profiles of removed institutions that were in use. */
    suspend fun deletePendingProfiles() {
        val registry = InstitutionManager.ensureLoaded(app)
        if (registry.pendingProfileDeletions.isEmpty()) return
        val left = withContext(Dispatchers.Main) { WebSessions.deleteProfiles(registry.pendingProfileDeletions) }
        withContext(Dispatchers.IO) { InstitutionManager.update(app) { it.copy(pendingProfileDeletions = left) } }
    }

    /** The student approved [host] as a sign-in page of [institution] (validated again here). */
    suspend fun approveSignInHost(institution: Institution, host: String): Boolean {
        val valid = InstitutionUrl.validSignInHost(host, institution.learnHost, com.lectra.app.BuildConfig.DEBUG) ?: return false
        val after = withContext(Dispatchers.IO) { InstitutionManager.update(app) { it.approveSignInHost(institution.id, valid) } }
        return after.find(institution.id)?.signInHosts?.contains(valid) == true
    }

    suspend fun resetSignInHosts(institution: Institution) {
        withContext(Dispatchers.IO) { InstitutionManager.update(app) { it.resetSignInHosts(institution.id) } }
    }

    /**
     * Clears [institution]'s own session. With a single shared WebView storage,
     * that storage holds only its owner's session: clearing it for another
     * institution would sign the owner out, so nothing is done then.
     */
    private suspend fun clearSession(institution: Institution) {
        val owner = InstitutionManager.ensureLoaded(app).sharedSessionOwner
        withContext(Dispatchers.Main) {
            if (WebSessions.mode() == WebSessions.Mode.SHARED && owner != institution.id) return@withContext
            suspendCancellableCoroutine { c -> WebSessions.clear(institution) { if (c.isActive) c.resume(Unit) } }
        }
    }
}

/** Evidence from Lectra's WebViews: an authenticated Learn page of an institution was seen. */
object InstitutionEvidence {
    fun onAuthenticatedPage(context: Context, institution: Institution, platform: LearnPlatform) {
        val known = InstitutionManager.state.value?.find(institution.id) ?: return
        if (known.verifiedAt != null && known.platform != LearnPlatform.UNKNOWN) return
        val app = context.applicationContext
        Thread {
            runCatching { InstitutionManager.update(app) { it.recordVerified(institution.id, platform, System.currentTimeMillis()) } }
        }.start()
    }
}

/** Messages shown to the student (English, like the rest of the interface). */
object InstitutionTexts {
    const val URL_HELP = "Enter your institution's Blackboard homepage or login page URL."
    const val URL_EXAMPLE = "https://psbacademyedu.blackboard.com"
    const val CHANGE_LATER = "You can change your institution anytime in Settings."
    const val NOT_TESTED = "Not tested"
    const val TESTED = "Tested institution"

    fun urlProblem(problem: InstitutionUrl.Problem): String = when (problem) {
        InstitutionUrl.Problem.EMPTY -> "Enter your institution's Blackboard address."
        InstitutionUrl.Problem.TOO_LONG -> "This address is too long."
        InstitutionUrl.Problem.MALFORMED -> "This is not a valid web address."
        InstitutionUrl.Problem.NOT_HTTPS -> "Lectra only uses secure (https) Blackboard addresses."
        InstitutionUrl.Problem.HAS_CREDENTIALS -> "Remove the user name or password from the address."
        InstitutionUrl.Problem.CUSTOM_PORT -> "Blackboard addresses do not use a custom port."
        InstitutionUrl.Problem.INVALID_HOST -> "Use your institution's Blackboard web address, not an IP address or a local name."
        InstitutionUrl.Problem.RESERVED_HOST -> "This address is not a public Blackboard site."
        InstitutionUrl.Problem.NOT_A_LEARN_HOST ->
            "This is a sign-in, Collaborate or Blackboard company address. Enter your institution's own Blackboard address."
    }

    fun changeProblem(change: InstitutionRegistry.Change): String = when (change) {
        is InstitutionRegistry.Change.UseKnown -> "This is ${change.known.name}. Choose \"${change.known.name} — Tested institution\" instead."
        is InstitutionRegistry.Change.AlreadyAdded -> "${change.existing.name} already uses this address."
        is InstitutionRegistry.Change.Invalid -> when (change.problem) {
            InstitutionRegistry.NameProblem.EMPTY -> "Enter the institution's name."
            InstitutionRegistry.NameProblem.TOO_LONG -> "The name is too long (${InstitutionNames.MAX_LENGTH} characters at most)."
        }
        InstitutionRegistry.Change.FixedAddress -> "The address of a tested institution cannot be changed."
        InstitutionRegistry.Change.NotFound -> "This institution no longer exists."
        is InstitutionRegistry.Change.Done -> ""
    }
}
