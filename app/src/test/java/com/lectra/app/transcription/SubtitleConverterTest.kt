package com.lectra.app.transcription

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.io.StringReader

class SubtitleConverterTest {
    private fun parse(text: String) = SubtitleConverter.parse(StringReader(text))

    @Test
    fun `WebVTT cues become timestamped lines without markup`() {
        val vtt = """
            WEBVTT - Lecture captions
            Kind: captions
            Language: en

            NOTE This block is a comment
            and spans two lines --> it must be ignored

            STYLE
            ::cue { color: yellow }

            intro
            00:00:01.000 --> 00:00:04.500 align:start position:10%
            <v Lecturer>Welcome to <b>algorithms</b> &amp; data structures.</v>

            00:04.500 --> 00:07.250
            Today: <c.yellow>binary</c> search
            and complexity &lt;O(log n)&gt;.

            01:02:03.004 --> 01:02:05.000
            &#233;t&#xE9; &nbsp;done
        """.trimIndent()
        val result = parse(vtt)
        assertEquals(SubtitleFormat.WEBVTT, result.format)
        assertEquals(
            listOf(
                TranscriptSegment(1_000, 4_500, "Welcome to algorithms & data structures."),
                TranscriptSegment(4_500, 7_250, "Today: binary search and complexity <O(log n)>."),
                TranscriptSegment(3_723_004, 3_725_000, "été done"),
            ),
            result.segments,
        )
    }

    @Test
    fun `SRT with BOM, CRLF and comma milliseconds`() {
        val srt = "${0xFEFF.toChar()}1\r\n00:00:00,500 --> 00:00:02,000\r\nHello\r\nstudents\r\n\r\n2\r\n00:00:02,000 --> 00:00:03,1\r\n<i>Second</i> line\r\n"
        val result = parse(srt)
        assertEquals(SubtitleFormat.SRT, result.format)
        assertEquals(listOf(TranscriptSegment(500, 2_000, "Hello students"), TranscriptSegment(2_000, 3_100, "Second line")), result.segments)
    }

    @Test
    fun `repeated rolling captions are merged and cues are sorted`() {
        val vtt = "WEBVTT\n\n00:00:05.000 --> 00:00:06.000\nlater\n\n00:00:01.000 --> 00:00:02.000\nsame\n\n00:00:02.000 --> 00:00:03.000\nSame\n"
        assertEquals(
            listOf(TranscriptSegment(1_000, 3_000, "same"), TranscriptSegment(5_000, 6_000, "later")),
            parse(vtt).segments,
        )
    }

    @Test
    fun `files without cues or text are rejected with a clear message`() {
        for ((text, message) in listOf(
            "" to "The captions file is empty.",
            "just some notes\nnot captions" to "This file is not a WebVTT or SRT captions file.",
            "WEBVTT\n\n00:00:01.000 --> 00:00:02.000\n<b></b>\n" to "The captions file contains no text.",
        )) {
            try {
                parse(text)
                fail("Expected an error for: $text")
            } catch (e: SubtitleException) {
                assertEquals(message, e.message)
            }
        }
    }

    @Test
    fun `control characters and invalid entities are dropped`() {
        assertEquals("a b", SubtitleConverter.cleanText("a\u0007\u0000b"))
        assertEquals("x", SubtitleConverter.cleanText("x&#0;&#xD800;&lrm;"))
    }

    @Test
    fun `subtitle files are recognised by name or type`() {
        assertTrue(SubtitleConverter.isSubtitleName("Week 1.VTT"))
        assertTrue(SubtitleConverter.isSubtitleName("a.srt"))
        assertFalse(SubtitleConverter.isSubtitleName("a.mp4"))
        assertFalse(SubtitleConverter.isSubtitleName(null))
        assertTrue(SubtitleConverter.isSubtitleMime("text/vtt; charset=utf-8"))
        assertTrue(SubtitleConverter.isSubtitleMime("application/x-subrip"))
        assertFalse(SubtitleConverter.isSubtitleMime("text/plain"))
    }

    @Test
    fun `written transcript has metadata and is readable by the viewer`() {
        val result = parse("WEBVTT\n\n00:00:01.000 --> 00:00:02.000\nHello\n")
        val file = File.createTempFile("lectra", ".txt")
        try {
            val metadata = TranscriptMetadata(title = "Week 1\nLecture", module = "Algorithms", recorded = "11/24/26", durationMs = 9_436_000)
            SubtitleConverter.writeTranscript(result, file, "week1.vtt", metadata, "2026-11-26 18:00")
            val text = file.readText(Charsets.UTF_8)
            assertTrue(text.startsWith("Lectra transcript\nSource: week1.vtt\nTitle: Week 1 Lecture\nModule: Algorithms\nRecorded: 11/24/26\nDuration: 02:37:16\n"))
            assertTrue(text.contains("From: WebVTT captions file (converted, not transcribed by Lectra)"))
            val lines = TranscriptReader.parse(text)
            assertEquals(listOf(TranscriptLine("00:00:01", "Hello")), lines)
        } finally {
            file.delete()
        }
    }

    @Test
    fun `metadata is cleaned, bounded and optional`() {
        assertEquals(emptyList<String>(), TranscriptMetadata().lines())
        assertEquals(emptyList<String>(), TranscriptMetadata(title = "  ", durationMs = 0).lines())
        val long = TranscriptMetadata(title = "x".repeat(500)).lines().single()
        assertEquals("Title: " + "x".repeat(200), long)
        assertEquals("01:00:00", TranscriptMetadata.duration(3_600_000))
    }
}
