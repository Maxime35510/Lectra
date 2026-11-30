package com.lectra.app.catalog

import com.lectra.app.model.BlackboardRecording
import com.lectra.app.web.CollaborateLaunch
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/**
 * Reading of Collaborate's recordings list, shared by Courses' hidden page
 * and the background check for new recordings (same script, same parsing).
 */
object RecordingsList {
    /**
     * Reads the recordings table Collaborate rendered. Besides the visible text,
     * it reads three booleans from the row's own data, which Collaborate already
     * sent to the student's page: `canDownload` (the instructor's "Allow recording
     * downloads" setting) and whether uploaded, embedded or automatic subtitles
     * exist. No link, token or other field is read. A flag that is missing stays
     * null, so Lectra shows the download as unknown rather than guessing.
     */
    val SCRIPT = """
        (() => JSON.stringify([...document.querySelectorAll('tr.recording-row-all-recordings')].map(row => {
          const button = row.querySelector('button[id^="recording-"][id${'$'}="-launch-dropdown-toggle"]');
          const id = (button?.id || '').replace(/^recording-/, '').replace(/-launch-dropdown-toggle${'$'}/, '');
          const text = (row.innerText || '').replace(/\s+/g, ' ').trim();
          const date = text.match(/Date:\s*(.*?)\s*Duration:/)?.[1] || '';
          const duration = text.match(/Duration:\s*([0-9:]+)/)?.[1] || '';
          let canDownload = null, subtitles = null;
          try {
            const scope = window.angular && angular.element(row).scope();
            const rec = scope && (scope.recording || scope.row);
            if (rec && rec.id === id) {
              if (typeof rec.canDownload === 'boolean') canDownload = rec.canDownload;
              subtitles = !!(rec.userSubtitles || rec.embeddedSubtitles || rec.asrSubtitles);
            }
          } catch (e) { }
          return { id, title: (button?.innerText || '').trim(), date, duration, noCaptionsText: /No captions/i.test(text), canDownload, subtitles };
        }).filter(x => /^[a-f0-9]{32}${'$'}/i.test(x.id))))()
    """.trimIndent()

    /** Parses the script's result (a JSON string holding an array). Throws on a malformed result. */
    fun parse(raw: String, courseId: String, courseName: String): List<BlackboardRecording> {
        val array = JSONArray(JSONTokener(raw).nextValue() as String)
        return List(array.length()) { index ->
            val item = array.getJSONObject(index)
            BlackboardRecording(
                id = item.getString("id"),
                courseId = courseId,
                courseName = courseName,
                title = item.getString("title"),
                date = item.optString("date"),
                duration = item.optString("duration"),
                captions = RecordingAccess.captions(item.optFlag("subtitles"), item.optBoolean("noCaptionsText")),
                authorizedDownload = RecordingAccess.download(item.optFlag("canDownload")),
                sourcePath = "/ultra/courses/$courseId${CollaborateLaunch.LEARN_SUFFIX}",
            )
        }
    }

    private fun JSONObject.optFlag(name: String): Boolean? = if (opt(name) is Boolean) getBoolean(name) else null
}
