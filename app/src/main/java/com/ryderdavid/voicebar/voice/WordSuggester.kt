package com.ryderdavid.voicebar.voice

import org.json.JSONObject

/**
 * Finishes the word being typed on Voicebar's keyboard: your own words first (the ones you type
 * most, and your personal dictionary), then English by how common it is (the bundled list,
 * most common first). Matches keep the case you started with: "Th" gives "The", "TH" gives "THE".
 */
class WordSuggester(
    /** English, most common first (assets/words_en.txt). */
    private val words: List<String>,
    /** Your personal dictionary's terms, read when suggesting. */
    private val extra: () -> Collection<String> = { emptyList() },
    /** How common each of [words] is, 0 to 255 (the log of its frequency); all alike when not given. */
    private val freqs: IntArray? = null,
) {
    /** The list in alphabetical order (lowercase), and each word's share of use, for [nextLetters]. */
    private val sorted: Array<String>
    private val weights: DoubleArray
    init {
        val order = words.indices.sortedBy { words[it].lowercase() }
        sorted = Array(order.size) { words[order[it]].lowercase() }
        weights = DoubleArray(order.size) { weight(freqs?.getOrNull(order[it]) ?: FREQ_TYPED) }
    }
    /** The next letter's odds at the start of a word, the same every time. */
    private var startOdds: FloatArray? = null

    /** Words you've typed on the keyboard, and how often. */
    private val typed = HashMap<String, Int>()

    /** Up to [n] words that finish [prefix], best first; none for an empty prefix. */
    @Synchronized fun suggest(prefix: String, n: Int = 3): List<String> {
        if (prefix.isEmpty()) return emptyList()
        val p = prefix.lowercase()
        val out = LinkedHashMap<String, String>()
        fun offer(w: String) {
            val l = w.lowercase()
            if (l.length > p.length && l.startsWith(p) && l !in out) out[l] = w
        }
        typed.entries.sortedByDescending { it.value }.forEach { offer(it.key) }
        extra().forEach { offer(it) }
        for (w in words) { if (out.size >= n) break; offer(w) }
        return out.values.take(n).map { caseLike(prefix, it) }
    }

    /**
     * How likely each letter, a to z, is to come next after [prefix] (the word being typed so far),
     * adding up to 1: every word that starts that way counts by how common it is, your own words
     * among them. Null when no word starts that way (a name, a typo), so taps go by place alone.
     */
    @Synchronized fun nextLetters(prefix: String): FloatArray? {
        val p = prefix.lowercase().replace('’', '\'')
        if (p.isEmpty()) startOdds?.let { return it }
        val mass = DoubleArray(26)
        fun add(w: String, weight: Double) {
            if (w.length > p.length && w.startsWith(p)) { val c = w[p.length]; if (c in 'a'..'z') mass[c - 'a'] += weight }
        }
        var i = lowerBound(p)
        while (i < sorted.size && sorted[i].startsWith(p)) { add(sorted[i], weights[i]); i++ }
        val own = typed.entries.map { it.key.lowercase() to it.value } + extra().map { it.lowercase() to 0 }
        // your own words, and your dictionary's (only where they aren't in the list already)
        for ((w, n) in own) if (n > 0 || lowerBound(w).let { j -> j >= sorted.size || sorted[j] != w }) add(w, weight(FREQ_TYPED) * maxOf(n, 1))
        val total = mass.sum()
        if (total <= 0.0) return null
        return FloatArray(26) { (mass[it] / total).toFloat() }.also { if (p.isEmpty()) startOdds = it }
    }

    /** The first word in [sorted] that's not before [p]. */
    private fun lowerBound(p: String): Int {
        var lo = 0; var hi = sorted.size
        while (lo < hi) { val m = (lo + hi) ushr 1; if (sorted[m] < p) lo = m + 1 else hi = m }
        return lo
    }

    /** A word typed on the keyboard (a word just finished by a space or punctuation). */
    @Synchronized fun learn(word: String) {
        if (word.length < 2 || word.any { !it.isLetter() && it != '\'' }) return
        // the dictionary's own capitals win ("I'm", names); otherwise remember it as typed
        val key = words.firstOrNull { it.equals(word, ignoreCase = true) } ?: if (word.all { it.isUpperCase() }) word.lowercase() else word
        typed[key] = (typed[key] ?: 0) + 1
        startOdds = null
        if (typed.size > MAX_TYPED) typed.entries.minByOrNull { it.value }?.let { typed.remove(it.key) }
    }

    @Synchronized fun save(): String = JSONObject(typed as Map<*, *>).toString()

    @Synchronized fun load(json: String?) {
        typed.clear()
        startOdds = null
        runCatching { val o = JSONObject(json ?: return); for (k in o.keys()) typed[k] = o.getInt(k) }
    }

    companion object {
        const val MAX_TYPED = 1000

        /** Each time you've typed a word counts as much as a fairly common word (about "said"). */
        const val FREQ_TYPED = 170

        /** A word's share of use from its 0-to-255 score: each 46 is about ten times as common. */
        fun weight(freq: Int): Double = Math.pow(10.0, freq / 46.0)

        /** [word] in the case [prefix] was typed in: capitalized, all capitals, or as the word has it. */
        fun caseLike(prefix: String, word: String): String = when {
            prefix.length > 1 && prefix.all { !it.isLetter() || it.isUpperCase() } -> word.uppercase()
            prefix[0].isUpperCase() -> word.replaceFirstChar { it.uppercaseChar() }
            else -> word
        }

        /** The word being typed: the letters (and apostrophes) right before the cursor. */
        fun currentWord(before: CharSequence?): String {
            val s = before?.toString() ?: return ""
            var i = s.length
            while (i > 0 && (s[i - 1].isLetter() || s[i - 1] == '\'' || s[i - 1] == '’')) i--
            return s.substring(i)
        }

        /**
         * [typed] right after the [swiped] word (the cursor still at its end) starts a new word, as
         * the swipe itself would have: a space goes in first. Letters and digits only; punctuation
         * still follows the word directly.
         */
        fun spaceAfterSwipe(before: CharSequence?, swiped: String?, typed: String): Boolean =
            swiped != null && typed.length == 1 && typed[0].isLetterOrDigit() && currentWord(before) == swiped

        /**
         * How much ⌫ takes back right after a swipe, as Gboard does: all of what the swipe [added]
         * (the word, and the space it put before it) when the text before the cursor still ends
         * with it; 0 (one letter, as usual) when it doesn't.
         */
        fun swipeToDelete(before: CharSequence?, added: String?): Int =
            if (!added.isNullOrEmpty() && before != null && before.endsWith(added)) added.length else 0
    }
}
