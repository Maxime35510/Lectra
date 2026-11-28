package com.lectra.app.util

import com.lectra.app.transcription.TranscriptLine
import com.lectra.app.transcription.TranscriptReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class DisplayTest {
    private val zone = ZoneId.of("Asia/Singapore")
    private fun ms(y: Int, mo: Int, d: Int, h: Int, mi: Int) = LocalDateTime.of(y, mo, d, h, mi).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun `module names drop codes and study mode but keep the subject`() {
        // Fictional names: institution code, term code, module code, subject, study mode.
        assertEquals("Example Studies", ModuleNames.short("XY T100 ABC123IT Example Studies FT"))
        assertEquals("Sample Topic and Practice", ModuleNames.short("XY T100 ABC124IT Sample Topic and Practice FT"))
        assertEquals("Python Programming", ModuleNames.short("Python Programming"))
        assertEquals("FT", ModuleNames.short("FT"))
        assertEquals("CS101", ModuleNames.short("CS101"))
        assertEquals("Ethics", ModuleNames.short("Ethics PT"))
        assertEquals("Ethics", ModuleNames.short("ABC Ethics PT"))
    }

    @Test
    fun `relative times are short and readable`() {
        val now = ms(2026, 11, 26, 10, 0)
        assertEquals("Just now", RelativeTime.format(now - 20_000, now, zone))
        assertEquals("Just now", RelativeTime.format(now + 5_000, now, zone)) // screen clock slightly behind
        assertEquals("5 min ago", RelativeTime.format(now - 5 * 60_000, now, zone))
        assertEquals("3 h ago", RelativeTime.format(ms(2026, 11, 26, 7, 0), now, zone))
        assertEquals("Yesterday", RelativeTime.format(ms(2026, 11, 25, 23, 0), now, zone))
        assertEquals("3 days ago", RelativeTime.format(ms(2026, 11, 23, 9, 0), now, zone))
        assertEquals("2 Nov", RelativeTime.format(ms(2026, 11, 2, 9, 0), now, zone))
    }

    @Test
    fun `collaborate dates are month first`() {
        assertEquals(ms(2026, 11, 24, 14, 5), RecordingDates.parse("11/24/26, 2:05 PM", zone))
        assertEquals(ms(2026, 1, 3, 9, 30), RecordingDates.parse("1/3/26, 9:30 am", zone))
        assertNull(RecordingDates.parse("24 Nov 2026", zone))
        assertNull(RecordingDates.parse("", zone))
    }

    @Test
    fun `transcripts are read with timestamps and searched`() {
        val text = """
            Lectra transcript
            Source: week5.m4a
            Model: whisper.cpp base.en-q5_1 · language: en

            [00:00:00.000 --> 00:00:04.500] Welcome to Python.
            [00:00:04.500 --> 00:00:09.000] A hash table gives constant time lookups. Hash it!
            [00:00:09.000 --> 00:00:12.000] Thank you.
        """.trimIndent()
        val lines = TranscriptReader.parse(text)
        assertEquals(3, lines.size)
        assertEquals(TranscriptLine("00:00:00", "Welcome to Python."), lines[0])
        assertEquals(listOf(1), TranscriptReader.search(lines, "HASH"))
        assertTrue(TranscriptReader.search(lines, "  ").isEmpty())
        assertEquals(listOf(2..5, 42..45), TranscriptReader.matchRanges(lines[1].text, "hash"))
        assertEquals(listOf(TranscriptLine(null, "plain text")), TranscriptReader.parse("plain text\n"))
    }

    @Test
    fun `lists show the recording's own part of a Collaborate title`() {
        val title = "CU T999 PSB901XY Distributed Systems FT / recording_4"
        assertEquals("recording_4", RecordingTitles.short(title))
        assertEquals("recording_4 · Distributed Systems", RecordingTitles.withModule(title, "CU T999 PSB901XY Distributed Systems FT"))
        // A local file keeps its own name, without a module.
        assertEquals("lectra_share_jfk", RecordingTitles.withModule("lectra_share_jfk", null))
        assertEquals("Lecture 3", RecordingTitles.withModule("Lecture 3", "Python"))
        // Nothing after the separator: keep the whole title.
        assertEquals("Week 1 /", RecordingTitles.short("Week 1 / "))
    }

    @Test
    fun `e-mail addresses wrap after the at sign`() {
        assertEquals("student@\u200Bexample.test", EmailDisplay.wrappable("student@example.test"))
    }
}
