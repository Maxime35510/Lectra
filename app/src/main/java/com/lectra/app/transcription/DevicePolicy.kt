package com.lectra.app.transcription

import android.app.ActivityManager
import android.content.Context
import java.io.File

/**
 * Automatic Whisper settings, so users never have to tune anything.
 *
 * whisper.cpp splits work evenly across threads, so a thread on a slow
 * "efficiency" core holds everyone back. Lectra therefore uses the number of
 * fast cores, capped at 6. A core is fast when the kernel's `cpu_capacity` is
 * at least half of the largest one (this separates Cortex-A5x efficiency
 * cores from performance cores even when their clock speeds are close). If
 * capacities are unavailable, the maximum frequency is used (at least 80 % of
 * the fastest core), then half of the cores.
 * On the owner's Snapdragon 8 Elite (capacities 6 x 792 + 2 x 1024) this gives
 * 6 threads: measured 16.7 s against 21.6 s with 4 threads for 3 minutes of
 * speech (docs/PHASE_5.md).
 */
object DevicePolicy {
    /** English model used by default on every phone (best speed/accuracy balance measured). */
    const val DEFAULT_MODEL_ID = "base.en-q5_1"
    const val LANGUAGE = "en"

    /** base.en peaked at about 400 MB of app memory (PSS) during the benchmark. */
    const val MIN_FREE_MEMORY_BYTES = 450L * 1024 * 1024

    private const val MAX_THREADS = 6
    private const val FAST_CAPACITY_RATIO = 0.5
    private const val FAST_FREQUENCY_RATIO = 0.8

    fun threads(capacities: List<Long>, maxFrequenciesKHz: List<Long>, availableProcessors: Int): Int {
        val cpus = availableProcessors.coerceAtLeast(1)
        val fast = countFast(capacities, FAST_CAPACITY_RATIO)
            ?: countFast(maxFrequenciesKHz, FAST_FREQUENCY_RATIO)
            ?: (cpus / 2)
        return fast.coerceIn(2, MAX_THREADS).coerceAtMost(maxOf(1, cpus))
    }

    private fun countFast(values: List<Long>, ratio: Double): Int? {
        val known = values.filter { it > 0 }
        if (known.isEmpty()) return null
        val top = known.max()
        return known.count { it >= top * ratio }
    }

    fun hasEnoughMemory(availableBytes: Long): Boolean = availableBytes >= MIN_FREE_MEMORY_BYTES

    /** Reads the phone's CPU layout (no permission needed). */
    fun threads(): Int {
        fun read(cpu: Int, path: String) = runCatching {
            File("/sys/devices/system/cpu/cpu$cpu/$path").readText().trim().toLong()
        }.getOrNull()
        val cpus = Runtime.getRuntime().availableProcessors()
        val ids = 0 until maxOf(cpus, 8).coerceAtMost(64)
        return threads(
            ids.mapNotNull { read(it, "cpu_capacity") },
            ids.mapNotNull { read(it, "cpufreq/cpuinfo_max_freq") },
            cpus,
        )
    }

    fun availableMemoryBytes(context: Context): Long {
        val manager = context.getSystemService(ActivityManager::class.java) ?: return Long.MAX_VALUE
        val info = ActivityManager.MemoryInfo()
        manager.getMemoryInfo(info)
        return info.availMem
    }
}
