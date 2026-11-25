package com.lectra.app.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FileNamesTest {
    @Test
    fun `keeps readable names and drops the extension`() {
        assertEquals("Lecture 3 - Graphs (part 1)", FileNames.sanitizeBase("Lecture 3 - Graphs (part 1).mp4"))
    }

    @Test
    fun `path separators and traversal cannot escape`() {
        val name = FileNames.sanitizeBase("../../etc/passwd.mp4")
        assertFalse(name.contains('/'))
        assertFalse(name.contains(".."))
        assertEquals("etc_passwd", name)
        assertFalse(FileNames.sanitizeBase("a\\b:c*d?.wav").contains(Regex("[\\\\:*?]")))
    }

    @Test
    fun `empty, dot-only and control names fall back`() {
        assertEquals("lecture", FileNames.sanitizeBase(""))
        assertEquals("lecture", FileNames.sanitizeBase(".."))
        assertEquals("lecture", FileNames.sanitizeBase("\u0000\u0001.mp4"))
        assertEquals("hidden", FileNames.sanitizeBase(".hidden"))
    }

    @Test
    fun `long names are bounded`() {
        assertTrue(FileNames.sanitizeBase("x".repeat(500) + ".mp4").length <= 80)
    }

    @Test
    fun `unicode letters are kept`() {
        assertEquals("Cours d'été", FileNames.sanitizeBase("Cours d'été.m4a").replace('_', '\''))
    }
}
