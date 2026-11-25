package com.lectra.app.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaRulesTest {
    private val aac = TrackInfo(1, MediaCapabilities.MIME_AAC, 9_435_370_667L, 48_000, 2, bitRate = 128_000)
    private val h264 = TrackInfo(0, "video/avc", 9_435_370_667L, width = 1728, height = 1080)
    private val mp3 = TrackInfo(0, "audio/mpeg", 20_000_000, 44_100, 2)
    private val vp9 = TrackInfo(0, "video/x-vnd.on2.vp9", 20_000_000)

    private fun probe(vararg tracks: TrackInfo, size: Long? = 527_862_950L) =
        MediaProbeResult("lecture.mp4", size, tracks.maxOf { it.durationUs ?: 0 }, tracks.toList())

    @Test
    fun `collaborate style mp4 allows every output`() {
        val p = probe(h264, aac)
        MediaOutput.entries.forEach { assertEquals(OutputAvailability.Available, MediaCapabilities.availability(p, it)) }
    }

    @Test
    fun `mp3 cannot be remuxed to m4a but can be prepared for whisper`() {
        val p = probe(mp3)
        assertTrue(MediaCapabilities.availability(p, MediaOutput.AUDIO_M4A) is OutputAvailability.Unavailable)
        assertTrue(MediaCapabilities.availability(p, MediaOutput.VIDEO_MP4) is OutputAvailability.Unavailable)
        assertEquals(OutputAvailability.Available, MediaCapabilities.availability(p, MediaOutput.WHISPER_WAV))
    }

    @Test
    fun `video-only and non-mp4 video codecs are reported`() {
        assertTrue(MediaCapabilities.availability(probe(h264), MediaOutput.WHISPER_WAV) is OutputAvailability.Unavailable)
        assertTrue(MediaCapabilities.availability(probe(vp9, aac), MediaOutput.VIDEO_MP4) is OutputAvailability.Unavailable)
        assertTrue(MediaCapabilities.availability(probe(h264, mp3), MediaOutput.VIDEO_MP4) is OutputAvailability.Unavailable)
    }

    @Test
    fun `wav size for the 2h37 lecture`() {
        // 9435.37 s x 16000 samples x 2 bytes + 44-byte header
        assertEquals(44L + 150_965_931L * 2, StoragePlanner.wavBytes(9_435_370_667L))
    }

    @Test
    fun `estimate sums selected outputs only`() {
        val p = probe(h264, aac)
        val wavOnly = StoragePlanner.estimate(p, setOf(MediaOutput.WHISPER_WAV))
        assertEquals(StoragePlanner.wavBytes(p.durationUs), wavOnly)
        val video = StoragePlanner.estimate(p, setOf(MediaOutput.VIDEO_MP4))
        assertEquals(527_862_950L, video)
        val audio = StoragePlanner.estimate(p, setOf(MediaOutput.AUDIO_M4A))
        assertTrue(audio in 150_000_000L..160_000_000L) // 128 kbit/s x 9435 s x 1.05
        val transcript = StoragePlanner.estimate(p, setOf(MediaOutput.TRANSCRIPT_TXT))
        assertTrue(transcript > wavOnly) // temporary WAV + text
        assertEquals(wavOnly + video + audio + transcript, StoragePlanner.estimate(p, MediaOutput.entries.toSet()))
    }

    @Test
    fun `peak estimate adds the largest output once`() {
        val p = probe(h264, aac)
        val all = MediaOutput.entries.toSet()
        assertEquals(StoragePlanner.estimate(p, all) + 527_862_950L, StoragePlanner.peakEstimate(p, all))
        assertEquals(0L, StoragePlanner.peakEstimate(p, emptySet()))
    }

    @Test
    fun `space check keeps a safety margin`() {
        assertTrue(StoragePlanner.hasEnoughSpace(100, 100 + StoragePlanner.SAFETY_MARGIN_BYTES))
        assertFalse(StoragePlanner.hasEnoughSpace(100, 99 + StoragePlanner.SAFETY_MARGIN_BYTES))
    }

    @Test
    fun `overall progress spans steps`() {
        assertEquals(0.75f, MediaProgress(MediaOutput.WHISPER_WAV, 1, 2, 0.5f).overall, 1e-6f)
        assertEquals(1f, MediaProgress(MediaOutput.WHISPER_WAV, 1, 2, 3f).overall, 1e-6f)
    }

    @Test
    fun `formatting`() {
        assertEquals("02:37:15", MediaFormatting.duration(9_435_370_667L))
        assertEquals("503.4 MB", MediaFormatting.bytes(527_862_950L))
        assertEquals("Audio: AAC · 48.0 kHz · stereo · 128 kbit/s", MediaFormatting.track(aac))
        assertEquals("Video: H.264 · 1728×1080", MediaFormatting.track(h264))
    }
}
