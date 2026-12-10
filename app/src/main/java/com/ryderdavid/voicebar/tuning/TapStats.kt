package com.ryderdavid.voicebar.tuning

import org.json.JSONObject
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot

/**
 * What the tap log ([com.ryderdavid.voicebar.voice.TapLog]) shows about one person's typing:
 * how often autocorrect steps in and is taken back, and where their taps land on the keys.
 * Read for the tuning page, as evidence for the tuning assistant, and to suggest an aim
 * correction from the taps themselves.
 */
class TapStats(
    val words: Int,
    val fixed: Int,
    val undone: Int,
    val taps: Int,
    /** Mean landing from the key's middle, in key sizes: + is right, + is low. */
    val meanX: Float,
    val meanY: Float,
    /** The same for each letter row, top to bottom: taps counted, then the two means. */
    val rows: List<Triple<Int, Float, Float>>,
    /** Letters whose taps land farthest off, with at least [MIN_KEY_TAPS] taps. */
    val keys: List<KeyAim>,
    /** Autocorrect's changes taken back most often: typed, what it became, times. */
    val undonePairs: List<Triple<String, String, Int>>,
    val medianGapMs: Long,
) {
    class KeyAim(val letter: Char, val taps: Int, val x: Float, val y: Float)

    val enoughToJudge get() = taps >= MIN_TAPS

    /** The aim correction the taps suggest, or null with too few taps or too small a lean to matter. */
    fun suggestedAim(): Pair<Float, Float>? {
        if (!enoughToJudge) return null
        // most of the lean, not all: the middle of a key is a safer guess than the far side of one
        val x = (meanX * AIM_SHARE).takeIf { abs(meanX) >= AIM_FLOOR } ?: 0f
        val y = (meanY * AIM_SHARE).takeIf { abs(meanY) >= AIM_FLOOR } ?: 0f
        if (x == 0f && y == 0f) return null
        return (Math.round(x * 100f) / 100f).coerceIn(-0.3f, 0.3f) to (Math.round(y * 100f) / 100f).coerceIn(-0.3f, 0.3f)
    }

    /** For the model: plain lines, no more than it needs. */
    fun evidence(): String = buildString {
        if (words == 0) { append("No typing has been logged yet."); return@buildString }
        append("From this person's last $words typed words (tap keyboard):\n")
        append("- Autocorrect changed $fixed of them (${percent(fixed, words)}).")
        if (fixed > 0) append(" The person took $undone of those changes back (${percent(undone, fixed)} of changes).")
        append('\n')
        if (medianGapMs > 0) append("- Typical gap between keys: $medianGapMs ms.\n")
        if (taps > 0) {
            append("- Taps land on average ${lean(meanX, "right", "left")} and ${lean(meanY, "low", "high")} of the key's middle (key sizes, $taps taps)")
            append(if (enoughToJudge) ".\n" else ": too few taps to rely on.\n")
            val names = listOf("top row", "middle row", "bottom row")
            rows.forEachIndexed { i, (n, x, y) -> if (n >= MIN_KEY_TAPS) append("  ${names[i]}: ${lean(x, "right", "left")}, ${lean(y, "low", "high")} ($n taps)\n") }
            if (keys.isNotEmpty()) append("- Keys hit farthest off centre: " + keys.joinToString("; ") { "${it.letter} ${lean(it.x, "right", "left")}, ${lean(it.y, "low", "high")} (${it.taps})" } + "\n")
        }
        if (undonePairs.isNotEmpty()) append("- Changes taken back most: " + undonePairs.joinToString(", ") { (t, f, n) -> "\"$t\" changed to \"$f\"" + if (n > 1) " ×$n" else "" } + "\n")
    }

    companion object {
        const val MIN_TAPS = 300
        const val MIN_KEY_TAPS = 15
        private const val AIM_SHARE = 0.7f
        private const val AIM_FLOOR = 0.04f
        private val ROWS = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")

        private fun percent(part: Int, whole: Int) = if (whole == 0) "0%" else "${Math.round(part * 100f / whole)}%"
        private fun lean(v: Float, plus: String, minus: String) =
            if (abs(v) < 0.005f) "centred" else String.format(java.util.Locale.US, "%.2f %s", abs(v), if (v > 0) plus else minus)

        val EMPTY = TapStats(0, 0, 0, 0, 0f, 0f, emptyList(), emptyList(), emptyList(), 0)

        fun read(file: File): TapStats {
            if (!file.isFile) return EMPTY
            var words = 0; var fixed = 0; var undone = 0
            val n = IntArray(26); val sx = DoubleArray(26); val sy = DoubleArray(26)
            val pairs = HashMap<Pair<String, String>, Int>()
            val gaps = ArrayList<Long>()
            runCatching {
                file.forEachLine { line ->
                    val j = runCatching { JSONObject(line) }.getOrNull() ?: return@forEachLine
                    if (j.has("undo")) {
                        undone++
                        val key = j.optString("undo") to j.optString("f")
                        pairs[key] = (pairs[key] ?: 0) + 1
                        return@forEachLine
                    }
                    val w = j.optString("w")
                    if (w.isEmpty()) return@forEachLine
                    words++
                    if (j.has("f")) fixed++
                    j.optLong("g").takeIf { it in 1..1499 }?.let { gaps += it }
                    val o = j.optJSONArray("o") ?: return@forEachLine
                    for (i in 0 until minOf(o.length(), w.length)) {
                        val p = o.optJSONArray(i) ?: continue
                        val k = w[i] - 'a'
                        val x = p.optDouble(0); val y = p.optDouble(1)
                        // a tap more than a key away from its letter was a correction's doing, not aim
                        if (k !in 0..25 || !x.isFinite() || !y.isFinite() || abs(x) > 1.0 || abs(y) > 1.0) continue
                        n[k]++; sx[k] += x; sy[k] += y
                    }
                }
            }
            val taps = n.sum()
            fun mean(letters: Iterable<Int>): Triple<Int, Float, Float> {
                val c = letters.sumOf { n[it] }
                return if (c == 0) Triple(0, 0f, 0f) else Triple(c, (letters.sumOf { sx[it] } / c).toFloat(), (letters.sumOf { sy[it] } / c).toFloat())
            }
            val all = mean(0..25)
            val keys = (0..25).filter { n[it] >= MIN_KEY_TAPS }
                .map { KeyAim('a' + it, n[it], (sx[it] / n[it]).toFloat(), (sy[it] / n[it]).toFloat()) }
                .sortedByDescending { hypot(it.x, it.y) }.take(6).filter { hypot(it.x, it.y) >= 0.08f }
            return TapStats(words, fixed, undone, taps, all.second, all.third,
                ROWS.map { row -> mean(row.map { it - 'a' }) }, keys,
                pairs.entries.sortedByDescending { it.value }.take(6).map { Triple(it.key.first, it.key.second, it.value) },
                gaps.sorted().let { if (it.isEmpty()) 0 else it[it.size / 2] })
        }
    }
}
