package com.ryderdavid.voicebar.voice

import com.ryderdavid.voicebar.tuning.T

/** Where a finger came down for a letter, in the keyboard's own coordinates. */
class Tap(val x: Float, val y: Float)

/** An ordinary letter or Space commit with points in the layout's key-size units. */
class TapEvidence internal constructor(
    internal val layout: KeyGrid,
    internal val base: Char?,
    internal val emitted: Char,
    internal val down: Tap,
    internal val roll: Tap?,
    internal val center: Boolean,
    internal val kind: Kind,
    internal val cadence: Cadence,
) {
    internal enum class Kind { DIRECT, OVERLAP, ROLL }
    internal enum class Cadence {
        UNKNOWN, FAST, MEDIUM, SLOW;

        companion object {
            fun of(delta: Long?) = when {
                delta == null || delta < 0L || delta > 1_000L -> UNKNOWN
                delta < T.tapCadenceFastMs.v -> FAST
                delta < T.tapCadenceMediumMs.v -> MEDIUM
                else -> SLOW
            }
        }
    }

    internal val measured: Tap get() = layout.toPixels(roll ?: down)
    internal fun fit(letter: Char): Float = layout.fitNormalized(roll ?: down, letter) * if (roll == null) 1f else T.tapRollWeight.v
}

/**
 * The letter keys where a [Tap] was made: a to z's centers ([centers], x and y pairs) and a key's
 * size, in the same coordinates as the tap.
 */
class KeyGrid(val centers: FloatArray, val keyW: Float, val keyH: Float) {
    private val valid = centers.size >= 52 && (0 until 52).all { centers[it].isFinite() } &&
        keyW.isFinite() && keyW > 0f && keyH.isFinite() && keyH > 0f

    internal fun normalized(x: Float, y: Float): Tap? = if (valid && x.isFinite() && y.isFinite()) {
        Tap((x - centers[0]) / keyW, (y - centers[1]) / keyH)
    } else null

    internal fun toPixels(t: Tap) = Tap(centers[0] + t.x * keyW, centers[1] + t.y * keyH)

    internal fun fitNormalized(t: Tap, c: Char): Float {
        val i = c - 'a'
        if (i !in 0..25) return Float.NEGATIVE_INFINITY
        if (!valid || !t.x.isFinite() || !t.y.isFinite()) return 0f
        val dx = (t.x - T.tapAimX.v - (centers[2 * i] - centers[0]) / keyW) / SIGMA
        val dy = (t.y - T.tapAimY.v - (centers[2 * i + 1] - centers[1]) / keyH) / SIGMA
        return -0.5f * (dx * dx + dy * dy)
    }

    /**
     * How well [t] fits a tap aimed at [c]: 0 at the key's middle, falling off as a bell curve with
     * the distance (taps aimed at a key spread about [SIGMA] of its size either way).
     */
    fun fit(t: Tap, c: Char): Float {
        val i = c - 'a'
        if (i !in 0..25) return Float.NEGATIVE_INFINITY
        if (!valid || !t.x.isFinite() || !t.y.isFinite()) return 0f
        val dx = (t.x - T.tapAimX.v * keyW - centers[2 * i]) / (keyW * SIGMA)
        val dy = (t.y - T.tapAimY.v * keyH - centers[2 * i + 1]) / (keyH * SIGMA)
        return -0.5f * (dx * dx + dy * dy)
    }

    /** Physical key adjacency, independent of where the finger landed. */
    fun neighbors(a: Char, b: Char): Boolean {
        if (a == b || a !in 'a'..'z' || b !in 'a'..'z' || !valid) return false
        val i = (a - 'a') * 2; val j = (b - 'a') * 2
        val dx = kotlin.math.abs(centers[i] - centers[j]) / keyW
        val dy = kotlin.math.abs(centers[i + 1] - centers[j + 1]) / keyH
        return dx <= 1.25f && dy <= 1.25f && dx * dx + dy * dy <= 2.05f
    }

    companion object {
        val SIGMA get() = T.tapSpread.v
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

/** Evidence from successful keyboard edits only, at one editor revision and one layout. */
internal class TapWindow {
    /** The word before the space as it reads ([word]) and as it was typed ([typed]: "ai" before it was put as "AI"). */
    data class Boundary(val word: String, val letters: List<TapEvidence>, val space: TapEvidence, val typed: String = word)
    data class Active(val word: String, val letters: List<TapEvidence>, val boundary: Boundary?)

    private var revision = -1L
    private var layout: KeyGrid? = null
    private var word = ""
    private val letters = ArrayList<TapEvidence>()
    private var boundary: Boundary? = null

    fun committed(before: String, text: String, contact: TapEvidence?, from: Long, to: Long) {
        if (contact == null || contact.emitted != text.singleOrNull()?.lowercaseChar()) {
            clear()
            return
        }
        if (revision != from || layout !== contact.layout) clear()
        val preceding = WordSuggester.currentWord(before)
        if (word != preceding || boundary?.let { !before.endsWith("${it.word} $word") } == true) {
            clear()
            return
        }
        if (contact.emitted == ' ') {
            if (word.isEmpty() || word.length >= WordSuggester.MAX_TOKEN) {
                clear()
                return
            }
            boundary = Boundary(word, letters.toList(), contact)
            word = ""
            letters.clear()
        } else {
            if (word.length >= WordSuggester.MAX_TOKEN) {
                clear()
                return
            }
            word += text
            letters += contact
            if (boundary?.let { it.word.length + 1 + word.length > WordSuggester.MAX_TOKEN } == true) boundary = null
        }
        revision = to
        layout = contact.layout
    }

    /**
     * The word being typed was finished by [space] and only put in other capitals ("ai" as "AI",
     * [fixed]): its taps still spell it, so it stays the word before the space. Anything else clears.
     */
    fun recased(before: String, fixed: String, space: TapEvidence, to: Long) {
        if (space.emitted != ' ' || layout !== space.layout || word.isEmpty() || WordSuggester.currentWord(before) != word ||
            fixed == word || !fixed.equals(word, ignoreCase = true)) {
            clear()
            return
        }
        boundary = Boundary(fixed, letters.toList(), space, typed = word)
        word = ""
        letters.clear()
        revision = to
    }

    fun active(before: String, expectedRevision: Long): Active? {
        if (revision != expectedRevision || word.isEmpty() || WordSuggester.currentWord(before) != word) return null
        val prior = boundary?.takeIf { before.endsWith("${it.word} $word") }
        return Active(word, letters.toList(), prior)
    }

    fun clear() {
        revision = -1L
        layout = null
        word = ""
        letters.clear()
        boundary = null
    }
}
