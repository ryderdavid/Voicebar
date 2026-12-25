package com.ryderdavid.voicebar.voice

import android.os.Process
import android.os.SystemClock
import com.ryderdavid.voicebar.AppLog
import java.io.File

/**
 * While a dictation runs, logs how busy this process is every two seconds: CPU as a share of one core,
 * and the page faults since the last reading (major faults mean memory being read back from swap).
 * Says which transcriber is running, so a busy recording can be told apart from a swap storm. Numbers only.
 * At the end (voicebar-495c), the whole dictation's CPU per second, with a warning past [BUDGET].
 */
object RecordLoad {
    /** Seconds of CPU per second of dictation the keyboard should stay under. */
    const val BUDGET = 0.5

    /** The end-of-dictation line: CPU seconds over [seconds] of dictation, warned past [BUDGET]. */
    fun summary(label: String, cpuMs: Long, ms: Long): String {
        val perSecond = cpuMs / ms.coerceAtLeast(1).toDouble()
        val head = if (perSecond > BUDGET) "over budget: " else ""
        return "$head$label used ${"%.1f".format(cpuMs / 1000.0)} s of CPU in ${"%.1f".format(ms / 1000.0)} s, " +
            "${"%.2f".format(perSecond)} s per second (budget ${"%.2f".format(BUDGET)})"
    }

    private fun faults(): Pair<Long, Long>? = runCatching {
        // /proc/self/stat: the process name is in parentheses; after it, minflt and majflt are fields 8 and 10
        val s = File("/proc/self/stat").readText()
        val f = s.substring(s.lastIndexOf(')') + 2).split(' ')
        f[7].toLong() to f[9].toLong()
    }.getOrNull()

    fun watch(label: String, active: () -> Boolean) {
        // off a phone (a plain JVM test) there's no clock to read and nothing worth logging
        val t0 = runCatching { SystemClock.elapsedRealtime() }.getOrNull() ?: return
        Thread({
            val cpu0 = Process.getElapsedCpuTime()
            var lastCpu = cpu0
            var lastAt = SystemClock.elapsedRealtime()
            var lastF = faults()
            // the first check comes after a reading: the caller starts this a moment before it counts as listening
            while (true) {
                Thread.sleep(2000)
                if (!active()) {
                    val line = summary(label, Process.getElapsedCpuTime() - cpu0, SystemClock.elapsedRealtime() - t0)
                    if (line.startsWith("over")) android.util.Log.w("VoicebarApp", "load: $line")
                    AppLog.log("load", line)
                    break
                }
                val cpu = Process.getElapsedCpuTime(); val at = SystemClock.elapsedRealtime()
                val f = faults()
                val pct = (cpu - lastCpu) * 100 / (at - lastAt).coerceAtLeast(1)
                val minor = if (f != null && lastF != null) f.first - lastF!!.first else -1
                val major = if (f != null && lastF != null) f.second - lastF!!.second else -1
                AppLog.log("load", "$label +${(at - t0) / 1000}s: cpu $pct% of a core, faults minor $minor major $major")
                lastCpu = cpu; lastAt = at; lastF = f
            }
        }, "voicebar-load").apply { isDaemon = true }.start()
    }
}
