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
     *
     * Collaborate shows ten recordings per page (newest first). The script is
     * run on every poll: it keeps the rows of each page it has read in the
     * page itself, presses Collaborate's own *Move to Next Page* while it is
     * enabled, and reports `complete` only once the last page was read. Rows
     * of a page that has not been replaced yet after a click are not read
     * twice; a page that does not change within 8 s is accepted as it is.
     */
    val SCRIPT = """
        (() => {
        const rows = [...document.querySelectorAll('tr.recording-row-all-recordings')].map(row => {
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
        }).filter(x => /^[a-f0-9]{32}${'$'}/i.test(x.id));
        const st = window.__lectraRead || (window.__lectraRead = { seen: {}, order: [], sig: null, at: 0, clicks: 0 });
        const sig = rows.length ? rows[0].id + ':' + rows.length : '';
        if (st.sig !== null && (sig === st.sig || !rows.length) && Date.now() - st.at < $PAGE_SETTLE_MS) return JSON.stringify({ complete: false, rows: [] });
        rows.forEach(r => { if (!st.seen[r.id]) { st.seen[r.id] = r; st.order.push(r.id); } });
        const next = document.querySelector('$NEXT_PAGE_BUTTON');
        if (rows.length && next && !next.disabled && st.clicks < $MAX_PAGES) {
          st.sig = sig; st.at = Date.now(); st.clicks++; next.click();
          return JSON.stringify({ complete: false, rows: [] });
        }
        return JSON.stringify({ complete: true, rows: st.order.map(id => st.seen[id]) }); })()
    """.trimIndent()

    /** One run of [SCRIPT]: [complete] once every page was read, else poll again. */
    class Page(val complete: Boolean, val recordings: List<BlackboardRecording>)

    /** Parses the script's result (a JSON string). Throws on a malformed result. */
    fun read(raw: String, courseId: String, courseName: String): Page {
        val value = JSONTokener(JSONTokener(raw).nextValue() as String).nextValue()
        // An array is the whole list (earlier single-page form, kept for its tests).
        if (value is JSONArray) return Page(true, recordings(value, courseId, courseName))
        val page = value as JSONObject
        return Page(page.getBoolean("complete"), recordings(page.getJSONArray("rows"), courseId, courseName))
    }

    /** The recordings of a complete result. Throws on a malformed result. */
    fun parse(raw: String, courseId: String, courseName: String): List<BlackboardRecording> = read(raw, courseId, courseName).recordings

    private fun recordings(array: JSONArray, courseId: String, courseName: String): List<BlackboardRecording> {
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

    /** Collaborate's own pager buttons (Angular `ng-click`, not translated). */
    const val NEXT_PAGE_BUTTON = """.recording-pagination button[ng-click="pagination.nextPage()"]"""
    const val PREVIOUS_PAGE_BUTTON = """.recording-pagination button[ng-click="pagination.prevPage()"]"""
    private const val PAGE_SETTLE_MS = 8_000
    private const val MAX_PAGES = 20

    private fun JSONObject.optFlag(name: String): Boolean? = if (opt(name) is Boolean) getBoolean(name) else null
}
