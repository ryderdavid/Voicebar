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
            // and where on the keyboard, as a share of the letter block, so a resized keyboard still lines up
            line.put("p", JSONArray().also { arr ->
                for (tap in taps) arr.put(place(tap, grid)?.let { JSONArray().put(it.first).put(it.second) } ?: JSONObject.NULL)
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

        /**
         * Where [tap] is across the letter block: x 0 at the middle of Q to 1 at the middle of P, y 0 at the
         * middle of the top row to 1 at the middle of the bottom row (outside 0..1 beyond them). A share, not
         * pixels or key sizes, so the same spot reads the same after the keyboard is resized.
         */
        internal fun place(tap: Tap?, grid: KeyGrid): Pair<Float, Float>? {
            val c = grid.centers
            val q = 'q' - 'a'; val p = 'p' - 'a'; val z = 'z' - 'a'
            if (tap == null || z * 2 + 1 >= c.size || !tap.x.isFinite() || !tap.y.isFinite()) return null
            val w = c[p * 2] - c[q * 2]; val h = c[z * 2 + 1] - c[q * 2 + 1]
            if (w <= 0f || h <= 0f) return null
            return (Math.round((tap.x - c[q * 2]) / w * 100f) / 100f) to (Math.round((tap.y - c[q * 2 + 1]) / h * 100f) / 100f)
        }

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
