package com.lectra.app.settings

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Lectra's Responsible Use Agreement, accepted once before any use of the
 * app (Lectra and Lectra Debug, every institution). It states how the student
 * may use what Lectra produces; it grants no permission by itself and never
 * replaces the provider's download option or an institution's authorization
 * for a module or a recording. A new [VERSION] asks again.
 */
object ResponsibleUseAgreement {
    /** v2 (Phase 7.8): the short first-launch wording below; v1 showed the full terms at launch. */
    const val VERSION = "rua-v2"

    /** First launch: short and plain. The full terms ([POINTS]) stay in Settings › About. */
    const val WELCOME_TITLE = "Study responsibly."
    const val WELCOME_TEXT = "Only download materials you have permission to use. " +
        "Keep them for personal study, not for sale or unauthorized sharing."
    const val CREDIT = "Made by Lou-Ming"

    const val TITLE = "Responsible Use Agreement"
    const val INTRO = "Lectra helps you revise lecture recordings and materials you are allowed to access. " +
        "These are the full terms behind \"Study responsibly\"."

    val POINTS = listOf(
        "Personal study only" to
            "Use the recordings, transcripts and files you get with Lectra only for your own personal study and revision.",
        "No sale or redistribution" to
            "Do not sell, share, publish or redistribute recordings, transcripts or course materials unless their owner allows it.",
        "Your institution's rules apply" to
            "Follow the rules of your institution, your lecturers and the content's owners, including any restriction on a module or a recording.",
        "This agreement is not a permission" to
            "Lectra downloads a recording only when the provider offers its download or when your institution's recorded " +
                "authorization allows it. Accepting this agreement does not replace those permissions.",
        "Your accounts and data" to
            "You sign in on the official pages of your institution and Google; Lectra never asks for your passwords. " +
                "Your files stay on your phone and in your own Google Drive.",
        "Provided as is" to
            "Lectra is free and provided as is, without warranty. You are responsible for how you use it.",
    )

    const val CHECKBOX = "I understand and agree."
    const val BUTTON = "Get started"

    /** True when [acceptedVersion] is the current agreement. */
    fun isAccepted(acceptedVersion: String?): Boolean = acceptedVersion == VERSION
}

/** What the student accepted, and when (epoch ms). */
data class AgreementAcceptance(val version: String, val acceptedAt: Long)

// One DataStore per process for this file (required by DataStore). Separate from the
// other preferences so that saving them can never remove the acceptance.
private val Context.responsibleUseStore by preferencesDataStore(name = "responsible_use")

class ResponsibleUseStore(context: Context) {
    private val store = context.applicationContext.responsibleUseStore

    /** The stored acceptance, or null if never accepted. */
    val acceptance: Flow<AgreementAcceptance?> = store.data.map { p ->
        val version = p[VERSION_KEY] ?: return@map null
        AgreementAcceptance(version, p[ACCEPTED_AT_KEY] ?: 0L)
    }

    suspend fun accept(now: Long = System.currentTimeMillis()) {
        store.edit {
            it[VERSION_KEY] = ResponsibleUseAgreement.VERSION
            it[ACCEPTED_AT_KEY] = now
        }
    }

    private companion object {
        val VERSION_KEY = stringPreferencesKey("accepted_version")
        val ACCEPTED_AT_KEY = longPreferencesKey("accepted_at")
    }
}
