package com.lectra.app.notifications

import android.content.Context
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import java.io.File

/**
 * Debug builds only: runs one check for new recordings now, for a phone test
 * of the background read (HONOR's power manager refuses forced job runs).
 * Triggered by `files/debug_recording_check` holding a course ID of the
 * active institution; the file is deleted when read.
 */
object DebugNotificationHooks {
    fun takeRecordingCheck(context: Context, institutionId: String) {
        val file = File(context.filesDir, "debug_recording_check")
        if (!file.isFile) return
        val courseId = runCatching { file.readText().trim() }.getOrNull()
        file.delete()
        if (courseId == null || !courseId.matches(Regex("_[0-9]{1,12}_1"))) return
        WorkManager.getInstance(context).enqueue(
            OneTimeWorkRequestBuilder<RecordingCheckWorker>()
                .setInputData(workDataOf("institution" to institutionId, "course" to courseId))
                .build(),
        )
    }
}

/** Debug builds only: `adb shell am broadcast -a com.lectra.app.debug.RECORDING_CHECK --es course _n_1` (DUMP-guarded). */
class DebugRecordingCheckReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: android.content.Intent) {
        val courseId = intent.getStringExtra("course")?.takeIf { it.matches(Regex("_[0-9]{1,12}_1")) } ?: return
        val institution = com.lectra.app.institution.InstitutionManager.load(context).active ?: return
        WorkManager.getInstance(context).enqueue(
            OneTimeWorkRequestBuilder<RecordingCheckWorker>()
                .setInputData(workDataOf("institution" to institution.id, "course" to courseId))
                .build(),
        )
    }
}
