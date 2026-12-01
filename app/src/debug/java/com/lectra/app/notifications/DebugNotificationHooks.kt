package com.lectra.app.notifications

import android.content.Context
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.lectra.app.catalog.CatalogStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File

/**
 * Debug builds only: runs one check for new recordings now, for a phone test
 * of the background read (HONOR's power manager refuses forced job runs).
 * Triggered by `files/debug_recording_check` holding a course ID of the
 * active institution; an optional second line `report-only` skips publication.
 * The file is deleted when read.
 */
object DebugNotificationHooks {
    fun takeRecordingCheck(context: Context, institutionId: String) {
        val file = File(context.filesDir, "debug_recording_check")
        if (!file.isFile) return
        val request = runCatching { file.readLines() }.getOrNull().orEmpty()
        val courseId = request.firstOrNull()?.trim()
        file.delete()
        if (courseId == null || !courseId.matches(Regex("_[0-9]{1,12}_1"))) return
        val reportOnly = request.getOrNull(1)?.trim() == "report-only"
        CoroutineScope(Dispatchers.IO).launch { enqueue(context, institutionId, courseId, reportOnly) }
    }

    internal fun enqueue(context: Context, institutionId: String, courseId: String, reportOnly: Boolean) {
        val account = CatalogStore(context, institutionId).lastAccount() ?: return
        WorkManager.getInstance(context).enqueue(
            OneTimeWorkRequestBuilder<RecordingCheckWorker>()
                .setInputData(workDataOf("institution" to institutionId, "course" to courseId, "account" to account,
                    "debugManual" to true, "debugReportOnly" to reportOnly))
                .build(),
        )
    }
}

/** Debug builds only: `adb shell am broadcast -a com.lectra.app.debug.RECORDING_CHECK --es course _n_1` (DUMP-guarded). */
class DebugRecordingCheckReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: android.content.Intent) {
        val courseId = intent.getStringExtra("course")?.takeIf { it.matches(Regex("_[0-9]{1,12}_1")) } ?: return
        val reportOnly = intent.getBooleanExtra("reportOnly", false)
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val institution = com.lectra.app.institution.InstitutionManager.load(context).active ?: return@launch
                DebugNotificationHooks.enqueue(context, institution.id, courseId, reportOnly)
            } finally {
                pending.finish()
            }
        }
    }
}
