package com.ryderdavid.voicebar

import android.os.Debug
import android.os.Process
import android.os.SystemClock
import android.util.Log
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Native allocations are invisible to the Java heap. Keep cheap counters at model/dictation
 * boundaries, and PSS/swap totals every two minutes, to correlate growth with native heap profiles.
 * No text, audio, prompts or settings are recorded. Logcat keeps the timeline beyond AppLog's
 * five-minute window; tools/native_heap.py collects it alongside dumpsys meminfo.
 */
object NativeHeapLog {
    const val TAG = "VoicebarMemory"
    private val started = AtomicBoolean(false)

    fun start() {
        if (!started.compareAndSet(false, true)) return
        event("process.start")
        // Reading PSS walks the process's mappings: never do that on the keyboard/audio thread.
        Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "voicebar-memory").apply { isDaemon = true }
        }.scheduleWithFixedDelay({
            runCatching {
                val info = Debug.MemoryInfo().also { Debug.getMemoryInfo(it) }
                record("periodic", " pss_kib=${info.totalPss} swap_kib=${info.getMemoryStat("summary.total-swap")}")
            }.onFailure { Log.w(TAG, "Couldn't sample process memory", it) }
        }, 0, 120, TimeUnit.SECONDS)
    }

    /** Fixed event names only; safe on the caller's thread and a no-op before Application starts. */
    fun event(name: String) {
        if (!started.get()) return
        runCatching { record(name) }.onFailure { Log.w(TAG, "Couldn't sample native heap", it) }
    }

    private fun record(name: String, extra: String = "") {
        val runtime = Runtime.getRuntime()
        val line = "event=$name pid=${Process.myPid()} elapsed_ms=${SystemClock.elapsedRealtime()}" +
            " native_alloc_bytes=${Debug.getNativeHeapAllocatedSize()}" +
            " native_size_bytes=${Debug.getNativeHeapSize()} native_free_bytes=${Debug.getNativeHeapFreeSize()}" +
            " java_alloc_bytes=${runtime.totalMemory() - runtime.freeMemory()}$extra"
        AppLog.log("memory", line)
        Log.i(TAG, line)
    }
}
