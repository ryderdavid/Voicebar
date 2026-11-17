package com.ryderdavid.voicebar.voice

/** Where a finger came down for a letter, in the keyboard's own coordinates. */
class Tap(val x: Float, val y: Float)

/**
 * The letter keys where a [Tap] was made: a to z's centers ([centers], x and y pairs) and a key's
 * size, in the same coordinates as the tap.
 */
class KeyGrid(val centers: FloatArray, val keyW: Float, val keyH: Float) {
    /**
     * How well [t] fits a tap aimed at [c]: 0 at the key's middle, falling off as a bell curve with
     * the distance (taps aimed at a key spread about [SIGMA] of its size either way).
     */
    fun fit(t: Tap, c: Char): Float {
        val i = c - 'a'
        if (i !in 0..25 || centers.size < 52) return Float.NEGATIVE_INFINITY
        val dx = (t.x - centers[2 * i]) / (keyW * SIGMA)
        val dy = (t.y - centers[2 * i + 1]) / (keyH * SIGMA)
        return -0.5f * (dx * dx + dy * dy)
    }

    /** Physical key adjacency, independent of where the finger landed. */
    fun neighbors(a: Char, b: Char): Boolean {
        if (a == b || a !in 'a'..'z' || b !in 'a'..'z' || centers.size < 52 || keyW <= 0 || keyH <= 0) return false
        val i = (a - 'a') * 2; val j = (b - 'a') * 2
        val dx = kotlin.math.abs(centers[i] - centers[j]) / keyW
        val dy = kotlin.math.abs(centers[i + 1] - centers[j + 1]) / keyH
        return dx <= 1.25f && dy <= 1.25f && dx * dx + dy * dy <= 2.05f
    }

    companion object {
        const val SIGMA = 0.45f
    }
}

/**
 * The taps behind the word at the cursor, letter by letter, for [WordSuggester.correct]. Kept in
 * step with the text itself: whatever it holds that the word no longer starts with is dropped,
 * and letters it never saw typed (a swipe's, a paste's) count as certain.
 */
class TapTrail {
    private val letters = StringBuilder()
    private val taps = ArrayList<Tap?>()

    /** The letter [ch] was typed (by [tap], or null when not by a tap), after [wordBefore]. */
    fun typed(wordBefore: String, ch: Char, tap: Tap?) {
        sync(wordBefore)
        letters.append(ch.lowercaseChar())
        taps += tap
    }

    /** The taps behind [word], one for each letter (null where it wasn't a tap); null with no taps at all. */
    fun forWord(word: String): List<Tap?>? {
        sync(word)
        return taps.toList().takeIf { l -> l.any { it != null } }
    }

    fun clear() { letters.setLength(0); taps.clear() }

    private fun sync(word: String) {
        val w = word.lowercase()
        var k = 0
        while (k < letters.length && k < w.length && letters[k] == w[k]) k++
        letters.setLength(k)
        while (taps.size > k) taps.removeAt(taps.size - 1)
        for (i in k until w.length) { letters.append(w[i]); taps += null }
    }
}
