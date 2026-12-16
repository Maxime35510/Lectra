package com.lectra.app.notifications

import com.lectra.app.catalog.RecordingsList
import com.lectra.app.model.Availability
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The list script's result is parsed the same way by Courses and the background check. Synthetic values only. */
class RecordingsListTest {
    private fun raw(vararg items: JSONObject): String = JSONObject.quote(JSONArray(items.toList()).toString())

    @Test
    fun parsesIdsTitlesAndFlags() {
        val id = "0123456789abcdef0123456789abcdef"
        val list = RecordingsList.parse(
            raw(JSONObject().put("id", id).put("title", "Example / recording_1").put("date", "11/24/26, 2:05 PM").put("duration", "02:20:00").put("canDownload", false).put("subtitles", false)),
            "_101_1", "CU T999 PSB901XY Example Module FT",
        )
        assertEquals(1, list.size)
        assertEquals(id, list[0].id)
        assertEquals(Availability.UNAVAILABLE, list[0].authorizedDownload)
        assertEquals("/ultra/courses/_101_1/outline/collab/launchRecordings", list[0].sourcePath)
        assertTrue(RecordingsList.parse(raw(), "_101_1", "").isEmpty())
        assertTrue(RecordingsList.SCRIPT.contains("recording-row-all-recordings"))
    }

    @Test
    fun readsEveryPageBeforeTheListIsComplete() {
        val first = "0123456789abcdef0123456789abcdef"
        val older = "fedcba9876543210fedcba9876543210"
        fun page(complete: Boolean, vararg ids: String) = JSONObject.quote(
            JSONObject().put("complete", complete).put("rows", JSONArray(ids.map { JSONObject().put("id", it).put("title", "Example / $it") })).toString(),
        )
        val moving = RecordingsList.read(page(false), "_101_1", "Example")
        assertEquals(false, moving.complete)
        assertTrue(moving.recordings.isEmpty())
        val done = RecordingsList.read(page(true, first, older), "_101_1", "Example")
        assertTrue(done.complete)
        assertEquals(listOf(first, older), done.recordings.map { it.id })
        // The script presses Collaborate's own Next page button, a bounded number of times.
        assertTrue(RecordingsList.SCRIPT.contains(RecordingsList.NEXT_PAGE_BUTTON))
        assertTrue(RecordingsList.SCRIPT.contains("st.clicks < 20"))
    }
}
