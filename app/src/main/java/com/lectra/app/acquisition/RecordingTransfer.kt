package com.lectra.app.acquisition

import kotlinx.coroutines.ensureActive
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlin.coroutines.coroutineContext

/** Bounded streaming copy, kept independent of Android for synthetic fixture tests. */
object RecordingTransfer {
    suspend fun copy(input: InputStream, output: OutputStream, expected: Long?, limit: Long, onProgress: (Long, Long?) -> Unit): Long {
        val buffer = ByteArray(256 * 1024)
        var copied = 0L
        while (true) {
            coroutineContext.ensureActive()
            val count = input.read(buffer)
            if (count < 0) break
            copied += count
            if (copied > limit) throw IOException("Recording exceeds available storage or size limit.")
            output.write(buffer, 0, count)
            onProgress(copied, expected)
        }
        if (copied == 0L || (expected != null && copied != expected)) throw IOException("Recording download was incomplete.")
        return copied
    }
}
