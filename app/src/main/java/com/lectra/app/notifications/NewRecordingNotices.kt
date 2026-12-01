package com.lectra.app.notifications

import android.content.Context
import com.lectra.app.model.BlackboardRecording
import com.lectra.app.util.ModuleNames
import com.lectra.app.util.RecordingTitles

/** "New recording available": one entry per recording, institution and account, whoever saw it first (Courses or a background check). */
object NewRecordingNotices {
    fun key(institutionId: String, account: String?, recordingId: String) = NotificationKeys.of("recording", institutionId, account, recordingId)

    suspend fun post(context: Context, institutionId: String, account: String?, recording: BlackboardRecording, show: Boolean) = Notifier.post(
        context,
        NotificationRequest(
            key = key(institutionId, account, recording.id),
            category = NotificationCategory.NEW_RECORDING,
            title = "New recording available",
            text = listOfNotNull(
                RecordingTitles.short(recording.title).ifBlank { null },
                recording.courseName.takeIf { it.isNotBlank() }?.let(ModuleNames::short),
            ).joinToString(" · ").ifBlank { "A new recording is on Blackboard" },
            institutionId = institutionId,
            account = account,
            target = TargetKind.COURSES,
            targetRef = recording.courseId.takeIf { it.matches(Regex("_[0-9]{1,12}_1")) },
        ),
        show = show,
    )
}
