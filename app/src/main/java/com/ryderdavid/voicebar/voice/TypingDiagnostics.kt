package com.ryderdavid.voicebar.voice

import android.os.SystemClock
import com.ryderdavid.voicebar.AppLog

/** Opt-in, bounded, content-free local timings. These exclude the editor and display presentation. */
internal class TypingDiagnostics {
    var enabled = false
    private var remaining = 128
    fun begin(): Long = if (enabled && remaining > 0) SystemClock.elapsedRealtimeNanos() else 0L
    fun end(start: Long, reason: String) {
        if (start == 0L || remaining-- <= 0) return
        val category = reason.takeIf { it in CATEGORIES } ?: "unchanged"
        AppLog.log("typing-perf", "local_us=${(SystemClock.elapsedRealtimeNanos() - start) / 1000} reason=$category")
    }
    companion object {
        private val CATEGORIES = setOf("unchanged", "ineligible", "protected", "candidate_cap", "no_candidate", "ambiguous", "local", "contextual", "legacy", "prefix")
    }
}
