package com.ryderdavid.voicebar.voice

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * What the keyboard saw of each typed word, kept on the phone to tune autocorrect from later: the word
 * as typed, where each tap landed on its key (in key sizes from the key's middle), how fast the typing
 * was, and what autocorrect did, with a note when ⌫ took the fix back. One JSON line each, the last
 * [MAX_LINES] kept. Never written for fields where nothing is learned (the caller checks).
 */
class TapLog(private val file: File) {
    private val pending = ArrayList<String>()

    @Synchronized fun record(word: String, fixedTo: String?, taps: List<Tap?>?, grid: KeyGrid?, gapMs: Long, now: Long = System.currentTimeMillis()) {
        val w = word.lowercase()
        if (w.length < 2 || w.length > 40) return
        val line = JSONObject().put("t", now).put("w", w).put("g", gapMs)
        fixedTo?.let { line.put("f", it) }
        if (taps != null && grid != null && taps.size == w.length) {
            line.put("o", JSONArray().also { arr ->
                for ((i, tap) in taps.withIndex()) arr.put(offset(tap, w[i], grid)?.let { JSONArray().put(it.first).put(it.second) } ?: JSONObject.NULL)
            })
        }
        pending += line.toString()
    }

    /** ⌫ took back autocorrect's [fixed], returning [typed]: the strongest sign it was wrong. */
    @Synchronized fun undone(typed: String, fixed: String, now: Long = System.currentTimeMillis()) {
        pending += JSONObject().put("t", now).put("undo", typed.lowercase()).put("f", fixed).toString()
    }

    @Synchronized fun flush() {
        if (pending.isEmpty()) return
        runCatching {
            file.appendText(pending.joinToString("\n", postfix = "\n"))
            pending.clear()
            trim()
        }
    }

    private fun trim() {
        if (file.length() < TRIM_AT_BYTES) return
        val lines = file.readLines()
        if (lines.size > MAX_LINES) file.writeText(lines.takeLast(MAX_LINES).joinToString("\n", postfix = "\n"))
    }

    @Synchronized fun clear() { pending.clear(); file.delete() }

    /** A line for the log: how many words, and the average place taps land on a key. */
    @Synchronized fun summary(): String {
        flush()
        if (!file.exists()) return "no taps kept"
        var words = 0; var undone = 0; var fixes = 0; var n = 0; var sx = 0.0; var sy = 0.0
        runCatching {
            file.forEachLine { l ->
                val j = runCatching { JSONObject(l) }.getOrNull() ?: return@forEachLine
                if (j.has("undo")) { undone++; return@forEachLine }
                words++
                if (j.has("f")) fixes++
                val o = j.optJSONArray("o") ?: return@forEachLine
                for (i in 0 until o.length()) { val p = o.optJSONArray(i) ?: continue; sx += p.getDouble(0); sy += p.getDouble(1); n++ }
            }
        }
        val mean = if (n > 0) String.format("mean landing %+.2f right, %+.2f low (key sizes, %d taps)", sx / n, sy / n, n) else "no tap positions"
        return "$words words kept, $fixes autocorrected, $undone taken back; $mean"
    }

    companion object {
        const val MAX_LINES = 5000
        private const val TRIM_AT_BYTES = 600_000L

        /** Where [tap] landed on key [c], from its middle, in key widths and heights; null for a non-letter or unreadable tap. */
        internal fun offset(tap: Tap?, c: Char, grid: KeyGrid): Pair<Float, Float>? {
            if (tap == null || c !in 'a'..'z') return null
            val i = (c - 'a') * 2
            val c0 = grid.centers
            if (i + 1 >= c0.size || !tap.x.isFinite() || !tap.y.isFinite()) return null
            val dx = (tap.x - c0[i]) / grid.keyW
            val dy = (tap.y - c0[i + 1]) / grid.keyH
            return (Math.round(dx * 100f) / 100f) to (Math.round(dy * 100f) / 100f)
        }
    }
}
