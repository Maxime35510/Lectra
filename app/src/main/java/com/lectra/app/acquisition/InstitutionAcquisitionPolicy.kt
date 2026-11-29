package com.lectra.app.acquisition

import com.lectra.app.model.Availability
import com.lectra.app.model.BlackboardRecording
import com.lectra.app.institution.Institution
import com.lectra.app.institution.KnownInstitutions

/**
 * An institution's own written authorization for students to download lecture
 * recordings for personal revision (Phase 7.6). It is part of the institution
 * profile, recorded with its evidence, and set by Lectra's maintainers one
 * institution at a time; a student can never create one. No institution has
 * one by default: only [InstitutionPolicies.PSB_ACADEMY] today, bound to
 * PSB Academy's tested profile (never to a name or an address a student types).
 */
class PersonalUsePolicy(
    val institutionId: String,
    val institutionName: String,
    /** Blackboard Learn host the policy applies to (exact). */
    val learnHost: String,
    /** The institution's statement, word for word. */
    val statement: String,
    val source: String,
    val recordedOn: String,
    /**
     * The statement says that materials of partners may follow other policies:
     * each module must then be confirmed by the student (their lecturer or
     * School confirmed it) before its recordings are downloaded.
     */
    val partnerCaveat: Boolean,
) {
    /** Words in a recording's own title that announce a restriction for that recording. */
    fun restrictedByTitle(title: String): Boolean = RESTRICTION_WORDS.containsMatchIn(title)

    private companion object {
        val RESTRICTION_WORDS = Regex(
            "\\b(no download|do not download|don'?t download|not for download|not to be downloaded|download(ing)? (is )?not (allowed|permitted)|" +
                "not for (distribution|circulation|sharing)|do not (share|distribute|circulate)|confidential|restricted)\\b",
            RegexOption.IGNORE_CASE,
        )
    }
}

object InstitutionPolicies {
    val PSB_ACADEMY = PersonalUsePolicy(
        institutionId = KnownInstitutions.PSB_ACADEMY_ID,
        institutionName = "PSB Academy",
        learnHost = KnownInstitutions.PSB_ACADEMY.learnHost,
        statement = "Unless prior approval is obtained by lecturers, students are not allowed to record (audio or video) lessons. " +
            "Students are allowed to download and use lesson materials from PSB Academy (including lecture recordings and " +
            "presentation slides) only for their personal revision. Different policies may apply for lesson materials by our " +
            "academic and industry partners - please check with your School for more information.",
        source = "Official PSB Academy slide shown at the start of lecture recordings (transcribed by the owner)",
        recordedOn = "2026-11-28",
        partnerCaveat = true,
    )

    private val all = listOf(PSB_ACADEMY)

    /**
     * The written authorization of [institution], or null. It applies only to
     * the tested profile it was recorded for: same profile ID, same
     * institution ID and same Learn host. An institution a student added
     * ("Other institution") never has one, whatever its name or address, and
     * no institution inherits another's.
     */
    fun forInstitution(institution: Institution?): PersonalUsePolicy? {
        if (institution == null) return null
        val known = KnownInstitutions.byId(institution.knownProfile) ?: return null
        return all.firstOrNull {
            it.institutionId == known.id && institution.id == known.id &&
                institution.learnHost == known.learnHost && it.learnHost.equals(institution.learnHost, ignoreCase = true)
        }
    }
}

/** The personal-use conditions the student accepts. They add to the institution's authorization; they never replace it. */
object PersonalUseTerms {
    const val VERSION = "personal-use-v1"
    const val TEXT = "I will use the recordings Lectra downloads only for my personal revision. " +
        "I will not sell, share, publish or redistribute them. " +
        "Lectra downloads a recording only when my institution allows it; this confirmation does not replace that permission."
}

/** What the student has confirmed for one institution and Blackboard account. */
data class InstitutionAccess(
    val policy: PersonalUsePolicy?,
    /** Modules whose recordings the student's lecturer or School confirmed (partner caveat). */
    val confirmedModules: Set<String> = emptySet(),
    val conditionsAccepted: Boolean = false,
) {
    companion object {
        val NONE = InstitutionAccess(policy = null)
    }
}

/** How Lectra may acquire one recording, decided before a job is created and again when it runs. */
enum class Eligibility(val route: DownloadRoute?) {
    /** Collaborate offers its own download (`canDownload = true`). */
    PROVIDER(DownloadRoute.PROVIDER_DOWNLOAD_ACTION),

    /** The institution's personal-use authorization applies and every confirmation is in place. */
    INSTITUTION(DownloadRoute.INSTITUTION_AUTHORIZED_PLAYBACK),

    /** The institution's authorization may apply, but this module is not confirmed yet (partner caveat). */
    CONFIRM_MODULE(null),

    /** The institution's authorization applies; the personal-use conditions are not accepted yet. */
    ACCEPT_CONDITIONS(null),

    /** The recording's own title announces a restriction. */
    RESTRICTED(null),

    /** Collaborate's download option is off and no institution authorization applies. */
    OFF(null),

    /** Collaborate's flag could not be read: nothing is assumed. */
    UNKNOWN(null),
    ;

    val queueable: Boolean get() = route != null

    /** The student can make it queueable from New lecture by confirming. */
    val needsConfirmation: Boolean get() = this == CONFIRM_MODULE || this == ACCEPT_CONDITIONS
}

/** Pure rules, unit-tested on the JVM. */
object AcquisitionEligibility {
    fun of(recording: BlackboardRecording, access: InstitutionAccess): Eligibility {
        val policy = access.policy
        return when {
            recording.authorizedDownload == Availability.AVAILABLE -> Eligibility.PROVIDER
            // An unread flag may be a page that did not render: never assume.
            recording.authorizedDownload == Availability.UNKNOWN -> Eligibility.UNKNOWN
            policy == null -> Eligibility.OFF
            policy.restrictedByTitle(recording.title) -> Eligibility.RESTRICTED
            policy.partnerCaveat && recording.courseId !in access.confirmedModules -> Eligibility.CONFIRM_MODULE
            !access.conditionsAccepted -> Eligibility.ACCEPT_CONDITIONS
            else -> Eligibility.INSTITUTION
        }
    }

    /** One sentence for the student. */
    fun explanation(eligibility: Eligibility, policy: PersonalUsePolicy?): String = when (eligibility) {
        Eligibility.PROVIDER -> "Collaborate offers this recording for download."
        Eligibility.INSTITUTION -> "${policy?.institutionName ?: "Your institution"} allows downloading lecture recordings for personal revision."
        Eligibility.CONFIRM_MODULE ->
            "${policy?.institutionName ?: "Your institution"} allows downloading its lecture recordings for personal revision, but " +
                "materials of its partners may follow other policies. Confirm below that your lecturer or School allowed it for this module."
        Eligibility.ACCEPT_CONDITIONS -> "Accept the personal-use conditions below to download this recording for your revision."
        Eligibility.RESTRICTED -> "This recording's title announces a restriction, so Lectra will not download it. Check with your lecturer."
        Eligibility.OFF ->
            "Collaborate's download option (\"Allow recording downloads\") is off for this session, so Lectra cannot download it " +
                "from Blackboard. You can watch it in the player, ask for the option to be turned on, or import a copy you were given."
        Eligibility.UNKNOWN ->
            "Lectra could not read Collaborate's download setting for this recording, so it will not download it. Refresh the module to check again."
    }
}

/**
 * What New lecture must ask before the selected recordings can be queued:
 * the modules to confirm (partner caveat) and the personal-use conditions.
 * [problem] is set when a recording cannot be downloaded at all; confirmations
 * never make such a recording downloadable.
 */
data class PermissionRequest(
    val policy: PersonalUsePolicy?,
    /** Module ID to module name. */
    val modulesToConfirm: Map<String, String>,
    val conditionsNeeded: Boolean,
    val problem: String?,
    /** At least one recording goes through the institution's authorization. */
    val institutionRoute: Boolean,
) {
    val ready: Boolean get() = problem == null && modulesToConfirm.isEmpty() && !conditionsNeeded

    companion object {
        fun of(recordings: List<BlackboardRecording>, access: InstitutionAccess): PermissionRequest {
            val decided = recordings.map { it to AcquisitionEligibility.of(it, access) }
            val blocking = decided.firstOrNull { (_, e) -> !e.queueable && !e.needsConfirmation }?.second
            return PermissionRequest(
                policy = access.policy,
                modulesToConfirm = decided.filter { it.second == Eligibility.CONFIRM_MODULE }
                    .associate { (r, _) -> r.courseId to r.courseName.ifBlank { r.courseId } },
                // Accepted once; asked as soon as a recording needs the institution route.
                conditionsNeeded = !access.conditionsAccepted &&
                    decided.any { it.second == Eligibility.CONFIRM_MODULE || it.second == Eligibility.ACCEPT_CONDITIONS },
                problem = blocking?.let { AcquisitionEligibility.explanation(it, access.policy) },
                institutionRoute = decided.any { it.second in setOf(Eligibility.INSTITUTION, Eligibility.CONFIRM_MODULE, Eligibility.ACCEPT_CONDITIONS) },
            )
        }
    }
}
