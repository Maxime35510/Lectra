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
}
