package com.lectra.app.work

import com.lectra.app.catalog.RecordingAccess
import com.lectra.app.model.Availability
import com.lectra.app.model.BlackboardRecording

/**
 * Decision rules for the planned opt-in "Automatically transcribe new
 * recordings" option (one switch per module). Pure Kotlin, unit-tested.
 *
 * Not connected to the interface or to any background work yet: Lectra
 * cannot download a Blackboard recording today (instructor setting, see
 * docs/PHASE_7.md), so the option would never do anything. These rules are
 * written now so that the behaviour is decided and tested before it exists:
 *
 * - only modules the student switched on, and only recordings first seen
 *   after the switch was turned on (never the whole back catalogue);
 * - only recordings whose download Blackboard explicitly allows;
 * - never a recording that already has a job in this account, whatever its
 *   status (a failed or cancelled job is retried by the student, not again
 *   automatically);
 * - nothing while the Blackboard session, the network preference, the free
 *   space or the charging preference says no.
 */
object AutoTranscribePolicy {
    data class ModuleOptIn(val courseId: String, val enabledAt: Long)

    data class Conditions(
        val sessionActive: Boolean,
        val wifiOnly: Boolean,
        val meteredNetwork: Boolean,
        val chargingOnly: Boolean,
        val charging: Boolean,
        val freeBytes: Long,
        /** Space one recording needs (download, audio preparation, outputs) with a margin. */
        val requiredBytes: Long,
    )

    enum class Blocker(val message: String) {
        SESSION("Blackboard session expired. Open Lectra and sign in again."),
        WIFI("Waiting for Wi-Fi."),
        CHARGER("Waiting for a charger."),
        SPACE("Not enough free space."),
    }

    /** Recordings that may be added to the queue automatically, oldest first. */
    fun candidates(
        recordings: List<BlackboardRecording>,
        firstSeen: Map<String, Long>,
        optIns: List<ModuleOptIn>,
        jobs: List<JobRecord>,
        accountKey: String?,
        acquisitionSupported: Boolean = RecordingAccess.ACQUISITION_SUPPORTED,
    ): List<BlackboardRecording> {
        if (!acquisitionSupported || accountKey == null || accountKey == com.lectra.app.catalog.AccountKey.UNKNOWN) return emptyList()
        val enabled = optIns.associate { it.courseId to it.enabledAt }
        val handled = jobs.filter { it.accountKey == accountKey }.mapNotNull { it.recordingId?.lowercase() }.toSet()
        return recordings
            .asSequence()
            .filter { r -> enabled[r.courseId]?.let { since -> (firstSeen[r.id] ?: Long.MIN_VALUE) >= since } == true }
            .filter { it.authorizedDownload == Availability.AVAILABLE }
            .filter { it.id.lowercase() !in handled }
            .distinctBy { it.id.lowercase() }
            .sortedBy { firstSeen[it.id] ?: 0L }
            .toList()
    }

    /** Why automatic processing must wait now, or an empty list when it may run. */
    fun blockers(c: Conditions): List<Blocker> = listOfNotNull(
        Blocker.SESSION.takeIf { !c.sessionActive },
        Blocker.WIFI.takeIf { c.wifiOnly && c.meteredNetwork },
        Blocker.CHARGER.takeIf { c.chargingOnly && !c.charging },
        Blocker.SPACE.takeIf { c.freeBytes < c.requiredBytes },
    )
}
