package com.ryderdavid.voicebar.swipe

import org.json.JSONArray
import org.json.JSONObject

/**
 * Words swiping learns from you (voicebar-acvo): a swipe put in its word, you took it back and typed
 * your own in its place (a name it didn't know, as a rule). Your word joins the swipe dictionary;
 * nothing is taken out of it, and no word is swapped for another.
 *
 * A learned word starts just below the word it replaced, so a swipe still gives that word unless
 * the swipe's shape (or the sentence) fits yours better. Kept after a swipe gives it, it counts for
 * a step more each time, up to a dictionary word's weight; changed back, a step less, and at none
 * it's forgotten. Unused for [FADE_MS], it loses a step.
 *
 * Only a real retake teaches: your word must be finished where the swipe's was (the same text before
 * it) within [WINDOW_MS], start with the same letter, end on the same key or one beside it, and be
 * about as long. Kept pure so it can be tested; the service runs it on the swipe thread.
 */
class SwipeLearner {
    /** A change to the swipe dictionary: [word] at [freq] (0 to 255), or taken out (null). */
    data class Change(val word: String, val freq: Int?)

    /** A learned [word]: [base] its weight at the first step, [step] how many it's climbed, [used] when last. */
    class Entry(val word: String, val base: Int, var step: Int, var used: Long)

    private class Swiped(val word: String, val tail: String, val at: Long)

    private val learned = LinkedHashMap<String, Entry>()
    private var last: Swiped? = null

    /** Goes up when a word is taken out by hand (the dictionary page), so the swipe dictionary is built again. */
    @Volatile var revision = 0L
        private set

    private fun weight(e: Entry): Int = (e.base + (e.step - 1) * STEP).coerceAtMost(maxOf(e.base, cap))

    /** The most a learned word counts for: a dictionary word's weight (swipe.personal_word_freq). */
    var cap = 160

    /** Every learned word with its weight, for building the swipe dictionary. */
    @Synchronized fun words(): List<Change> = learned.values.map { Change(it.word, weight(it)) }

    @Synchronized fun entries(): List<Entry> = learned.values.sortedByDescending { it.used }

    /**
     * A swipe put in [word] after [tail] (the text before it). If the last swipe was somewhere else and
     * still stands, it was kept.
     */
    @Synchronized fun swiped(word: String, tail: String, now: Long): List<Change> {
        val out = settle(tail, now)
        last = Swiped(word, tail(tail), now)
        return out
    }

    /**
     * You finished [word] after [tail] (typed it, picked it from the strip, or swiped again there).
     * In place of the last swipe's word, that's a retake: the swipe's word goes down if it was
     * learned, and yours is learned (or goes up) when it fits the swipe and [freqOf] (the swipe
     * dictionary) doesn't have it yet. Anywhere else, the last swipe was kept.
     */
    @Synchronized fun finished(word: String, tail: String, now: Long, freqOf: (String) -> Int?): List<Change> {
        val s = last?.takeIf { it.tail == tail(tail) && now - it.at <= WINDOW_MS } ?: return settle(tail, now)
        last = null
        if (norm(s.word) == norm(word)) return emptyList()
        val out = ArrayList<Change>()
        learned[norm(s.word)]?.let { out += down(it) }
        if (fits(word, s.word)) {
            val e = learned[norm(word)]
            if (e != null) out += up(e, now)
            else if (learnable(word) && freqOf(word) == null) {
                val below = freqOf(s.word)?.let { it - 1 } ?: START
                val n = Entry(word, below.coerceIn(1, START), 1, now)
                learned[norm(word)] = n
                while (learned.size > KEEP) learned.values.minByOrNull { it.used }?.let { learned.remove(norm(it.word)); out += Change(it.word, null) }
                out += Change(word, weight(n))
            }
        }
        return out
    }

    /** Words unused for [FADE_MS] or more lose a step for each such stretch; at none, they're forgotten. */
    @Synchronized fun fade(now: Long): List<Change> {
        val out = ArrayList<Change>()
        for (e in learned.values.toList()) {
            val stretches = ((now - e.used) / FADE_MS).toInt()
            if (stretches <= 0) continue
            e.step -= stretches; e.used += stretches * FADE_MS
            out += if (e.step <= 0) { learned.remove(norm(e.word)); Change(e.word, null) } else Change(e.word, weight(e))
        }
        return out
    }

    /** Takes [word] out by hand. */
    @Synchronized fun remove(word: String) { if (learned.remove(norm(word)) != null) revision++ }

    private fun settle(tail: String, now: Long): List<Change> {
        val s = last ?: return emptyList()
        if (s.tail == tail(tail) && now - s.at <= WINDOW_MS) return emptyList()
        last = null
        return learned[norm(s.word)]?.let { up(it, now) } ?: emptyList()
    }

    private fun up(e: Entry, now: Long): List<Change> {
        e.used = now
        if (weight(e) >= maxOf(e.base, cap)) return emptyList()
        e.step++
        return listOf(Change(e.word, weight(e)))
    }

    private fun down(e: Entry): List<Change> {
        e.step--
        if (e.step > 0) return listOf(Change(e.word, weight(e)))
        learned.remove(norm(e.word))
        return listOf(Change(e.word, null))
    }

    @Synchronized fun save(): String = JSONObject().apply {
        for (e in learned.values) put(e.word, JSONArray().put(e.base).put(e.step).put(e.used))
    }.toString()

    @Synchronized fun load(json: String?) {
        learned.clear(); last = null
        runCatching {
            val o = JSONObject(json ?: return)
            for (w in o.keys()) o.getJSONArray(w).let { a -> learned[norm(w)] = Entry(w, a.getInt(0), a.getInt(1), a.getLong(2)) }
        }
    }

    companion object {
        /** A swipe's word is watched this long for being typed over. */
        const val WINDOW_MS = 2 * 60_000L
        /** The most a new word starts at (below the word it replaced when that's rarer). */
        const val START = 60
        /** What each time kept adds. */
        const val STEP = 25
        /** Unused this long, a learned word loses a step. */
        const val FADE_MS = 21L * 24 * 60 * 60_000L
        /** At most this many learned words; the least recently used goes first. */
        const val KEEP = 500

        private fun norm(w: String) = w.lowercase()
        private fun tail(text: String) = text.trimEnd().takeLast(32)

        /** Letters a to z only (all a swipe can spell), 2 to 32 of them. */
        fun learnable(word: String) = word.length in 2..32 && word.all { it.lowercaseChar() in 'a'..'z' }

        private val ROWS = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
        private val SHIFT = floatArrayOf(0f, 0.5f, 1.5f)
        private fun at(c: Char): Pair<Float, Int>? {
            for ((r, row) in ROWS.withIndex()) row.indexOf(c).takeIf { it >= 0 }?.let { return it + SHIFT[r] to r }
            return null
        }
        private fun beside(a: Char, b: Char): Boolean {
            if (a == b) return true
            val (ax, ar) = at(a) ?: return false
            val (bx, br) = at(b) ?: return false
            return kotlin.math.abs(ar - br) <= 1 && kotlin.math.abs(ax - bx) <= 1.01f
        }

        /** Whether [typed] could be what a swipe that gave [swiped] meant: same first letter, last key the same or beside it, about as long. */
        fun fits(typed: String, swiped: String): Boolean {
            val t = typed.lowercase(); val s = swiped.lowercase().filter { it in 'a'..'z' }
            if (t.isEmpty() || s.isEmpty() || t[0] != s[0] || !beside(t.last(), s.last())) return false
            return kotlin.math.abs(t.length - s.length) <= maxOf(2, s.length / 2)
        }

        @Volatile private var shared: SwipeLearner? = null
        /** The one the keyboard and the settings share, loaded from [com.ryderdavid.voicebar.Prefs.SWIPE_LEARNED]. */
        fun of(context: android.content.Context): SwipeLearner = shared ?: synchronized(this) {
            shared ?: SwipeLearner().also { it.load(com.ryderdavid.voicebar.Prefs.get(context).getString(com.ryderdavid.voicebar.Prefs.SWIPE_LEARNED, null)); shared = it }
        }
        fun save(context: android.content.Context) {
            val l = shared ?: return
            com.ryderdavid.voicebar.Prefs.get(context).edit().putString(com.ryderdavid.voicebar.Prefs.SWIPE_LEARNED, l.save()).apply()
        }
    }
}
