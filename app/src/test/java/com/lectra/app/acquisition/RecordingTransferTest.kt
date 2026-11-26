package com.lectra.app.acquisition

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException

class RecordingTransferTest {
    private val syntheticPayload = ByteArray(600_000) { (it % 251).toByte() }

    @Test fun `streams a synthetic payload with progress and exact length`() { runBlocking {
        val output = ByteArrayOutputStream()
        val progress = mutableListOf<Long>()
        val total = RecordingTransfer.copy(ByteArrayInputStream(syntheticPayload), output, syntheticPayload.size.toLong(), 1_000_000) { done, _ -> progress += done }
        assertEquals(syntheticPayload.size.toLong(), total)
        assertArrayEquals(syntheticPayload, output.toByteArray())
        assertEquals(total, progress.last())
    } }

    @Test fun `rejects incomplete or oversized transfer`() { runBlocking {
        assertThrows(IOException::class.java) {
            runBlocking { RecordingTransfer.copy(ByteArrayInputStream(syntheticPayload), ByteArrayOutputStream(), 700_000, 1_000_000) { _, _ -> } }
        }
        assertThrows(IOException::class.java) {
            runBlocking { RecordingTransfer.copy(ByteArrayInputStream(syntheticPayload), ByteArrayOutputStream(), null, 300_000) { _, _ -> } }
        }
    } }
}
