package com.ryderdavid.voicebar.voice

import org.json.JSONObject

/**
 * Finishes the word being typed on Voicebar's keyboard: your own words first (the ones you type
 * most, and your personal dictionary), then English by how common it is (the bundled list,
 * most common first). Matches keep the case you started with: "Th" gives "The", "TH" gives "THE".
 */
internal class LegacyWordSuggester(
    /** English, most common first (assets/words_en.txt). */
    private val words: List<String>,
    /** Your personal dictionary's terms, read when suggesting. */
    private val extra: () -> Collection<String> = { emptyList() },
    /** How common each of [words] is, 0 to 255 (the log of its frequency); all alike when not given. */
    private val freqs: IntArray? = null,
) {
    /** The list in alphabetical order (lowercase), and each word's share of use, for [nextLetters]. */
    private val sorted: Array<String>
    private val sortedFreq: IntArray
    private val weights: DoubleArray
    init {
        val order = words.indices.sortedBy { words[it].lowercase() }
        sorted = Array(order.size) { words[order[it]].lowercase() }
        sortedFreq = IntArray(order.size) { freqs?.getOrNull(order[it]) ?: FREQ_TYPED }
        weights = DoubleArray(order.size) { weight(sortedFreq[it]) }
    }
    /** [sorted]'s indices by word length, for [correct]. */
    private val byLength: Map<Int, IntArray> by lazy { sorted.indices.groupBy { sorted[it].length }.mapValues { it.value.toIntArray() } }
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

    /**
     * One slip's correction: what it gives up in where the taps landed, how common it is, how many
     * letters it changes in place, and whether it keeps the word's length (keys hit beside, or two
     * swapped) rather than adding or dropping a letter.
     */
    private class Slip(val cost: Float, val freq: Int, val subs: Int, val sameLength: Boolean) {
        val score get() = -cost + FREQ_WEIGHT * lnWeight(freq)
    }

    /**
     * What [word], typed with [taps] (one for each letter, null where it wasn't a tap) on [grid],
     * was most likely meant to be, when that's clearly another word; null to leave it as typed.
     * Only by one slip: a letter or two hit on a neighbor key (likelier the nearer the tap was to
     * it), two letters swapped, one doubled or extra, or one missed.
     *
     * Without a language model ([lm] null, or it can't say), only a word that isn't one you use is
     * changed: among the words one slip away, how common each is decides, and the best has to beat
     * the next by a clear margin. A word in the list that's rare there (often a common misspelling
     * of a common word, like "teh") can be changed too, but only for a word far likelier than it.
     *
     * With one, the words before decide too ([lm] weighs a list of words as the next one, in
     * natural-log units), and a real word can be changed as well: "or" after "I'm not finding" is
     * likely "it". Only when there are words before ([realWordsToo]), only for a slip that keeps its
     * length ("yours" and "your" are both meant, and which depends on what comes after), and it has
     * to lose by [WORD_LM_MARGIN] (where the taps landed and the context together), so taps
     * squarely on its keys keep it. Never a word put back after a fix, nor one of yours that isn't
     * in the list (a name, say).
     */
    @Synchronized fun correct(word: String, taps: List<Tap?>, grid: KeyGrid, lm: ((List<String>) -> FloatArray?)? = null, realWordsToo: Boolean = true): String? {
        val w = word.lowercase().replace('’', '\'')
        if (w.length < 2 || taps.size != w.length || w.any { it !in 'a'..'z' && it != '\'' } || w.none { it in 'a'..'z' }) return null
        if (w in kept) return null
        val own = ownWords()
        val listed = exact(w)
        val typedFreq = if (listed >= 0) sortedFreq[listed] else -1
        val real = listed >= 0 || own.containsKey(w)
        // without a model, a word you use or a common one is never changed; with one, a word of yours
        // that isn't in the list never is
        val plainKeeps = own.containsKey(w) || typedFreq >= KNOWN_FREQ
        if ((lm == null || (real && !realWordsToo)) && plainKeeps) return null
        if (own.containsKey(w) && listed < 0) return null
        val slips = slips(w, taps, grid, own, if (lm != null) 2 else plainMaxSubs(w))
            .let { all -> if (lm != null && plainKeeps) all.filterValues { it.sameLength } else all }
        if (slips.isEmpty()) return null
        fun plain(): String? {
            if (plainKeeps) return null
            val ranked = slips.entries.filter { it.value.subs <= plainMaxSubs(w) }.sortedByDescending { it.value.score }
            val best = ranked.firstOrNull() ?: return null
            val next = ranked.getOrNull(1)?.value?.score ?: Float.NEGATIVE_INFINITY
            if (best.value.score - next < MARGIN) return null
            // a listed word gives way only to a far likelier one
            if (typedFreq >= 0 && best.value.score - FREQ_WEIGHT * lnWeight(typedFreq) < LISTED_MARGIN) return null
            return caseLike(word, best.key)
        }
        if (lm == null) return plain()

        // the likeliest few by the taps, and the word as typed when it's a word, weighed in context
        val alts = slips.entries.sortedByDescending { it.value.score }.take(LM_CANDIDATES)
        val asked = alts.map { it.key } + if (real) listOf(w) else emptyList()
        val lms = lm(asked)?.takeIf { it.size == asked.size && it.all { s -> !s.isNaN() } } ?: return plain()
        val totals = alts.mapIndexed { i, (cand, s) -> cand to (-s.cost + LM_WEIGHT * lms[i] + LM_FREQ_WEIGHT * lnWeight(s.freq)) }.sortedByDescending { it.second }
        val (best, top) = totals.first()
        val next = totals.getOrNull(1)?.second ?: Float.NEGATIVE_INFINITY
        if (top - next < MARGIN) return null
        if (real) {
            val asTyped = LM_WEIGHT * lms.last() + LM_FREQ_WEIGHT * lnWeight(if (typedFreq >= 0) typedFreq else FREQ_TYPED)
            val margin = if (typedFreq in 0 until KNOWN_FREQ && !own.containsKey(w)) LISTED_LM_MARGIN else WORD_LM_MARGIN
            if (top - asTyped < margin) return null
        }
        return caseLike(word, best)
    }

    private fun plainMaxSubs(w: String) = if (w.length <= 4) 1 else 2

    /** The words one slip from [w] (lowercase) that are in the list or [own], with what each slip gives up. */
    private fun slips(w: String, taps: List<Tap?>, grid: KeyGrid, own: Map<String, Int>, maxSubs: Int): Map<String, Slip> {
        // what each tap gives up as each letter, against the letter it typed (only near keys)
        val cost = Array(w.length) { i ->
            val t = taps[i]
            FloatArray(26) { c ->
                when {
                    'a' + c == w[i] -> 0f
                    t == null || w[i] !in 'a'..'z' -> Float.NEGATIVE_INFINITY
                    else -> (grid.fit(t, 'a' + c) - grid.fit(t, w[i])).let { if (it < -MAX_LETTER_COST) Float.NEGATIVE_INFINITY else it }
                }
            }
        }
        val out = HashMap<String, Slip>()
        fun offer(cand: String, slip: Float, freq: Int, subs: Int = 0) {
            if (cand == w || freq < MIN_FREQ) return
            val s = Slip(slip, freq, subs, cand.length == w.length)
            if (s.score > (out[cand]?.score ?: Float.NEGATIVE_INFINITY)) out[cand] = s
        }
        // letters hit on a neighbor key
        fun subs(cand: String): Pair<Float, Int>? {
            var n = 0; var c = 0f
            for (i in w.indices) {
                if (cand[i] == w[i]) continue
                if (cand[i] !in 'a'..'z' || ++n > maxSubs) return null
                val k = cost[i][cand[i] - 'a']
                if (k == Float.NEGATIVE_INFINITY) return null
                c += k
            }
            return if (n == 0 || c < -MAX_SLIP_COST) null else -c to n
        }
        byLength[w.length]?.forEach { j -> subs(sorted[j])?.let { (c, n) -> offer(sorted[j], c, sortedFreq[j], n) } }
        for ((o, _) in own) if (o.length == w.length) subs(o)?.let { (c, n) -> offer(o, c, FREQ_TYPED, n) }
        // two letters swapped, one too many, one missed
        fun known(cand: String, slip: Float) {
            if (own.containsKey(cand)) offer(cand, slip, FREQ_TYPED)
            exact(cand).takeIf { it >= 0 }?.let { offer(cand, slip, sortedFreq[it]) }
        }
        for (i in 0 until w.length - 1) if (w[i] != w[i + 1]) known(w.substring(0, i) + w[i + 1] + w[i] + w.substring(i + 2), SWAP_COST)
        if (w.length >= 3) for (i in w.indices) known(w.removeRange(i, i + 1), EXTRA_COST)
        fun missing(cand: String) = (0 until cand.length).any { i -> cand.regionMatches(0, w, 0, i) && cand.regionMatches(i + 1, w, i, w.length - i) }
        byLength[w.length + 1]?.forEach { j -> if (missing(sorted[j])) offer(sorted[j], MISSED_COST, sortedFreq[j]) }
        for ((o, _) in own) if (o.length == w.length + 1 && missing(o)) offer(o, MISSED_COST, FREQ_TYPED)
        return out
    }

    /** Words changed and put back with ⌫ (lowercase): meant as typed, never changed again. */
    private val kept = HashSet<String>()

    /** A word that was changed and put back with ⌫: it's meant, and never changed again. */
    @Synchronized fun keep(word: String) {
        if (word.isEmpty()) return
        val key = words.firstOrNull { it.equals(word, ignoreCase = true) } ?: word
        typed[key] = maxOf(typed[key] ?: 0, KNOWN_TYPED)
        kept += word.lowercase().replace('’', '\'')
        startOdds = null
    }

    /** Your words (lowercase): ones you've typed at least [KNOWN_TYPED] times, and your dictionary's. */
    private fun ownWords(): Map<String, Int> {
        val out = HashMap<String, Int>()
        for ((k, n) in typed) if (n >= KNOWN_TYPED) out[k.lowercase().replace('’', '\'')] = n
        for (t in extra()) out[t.lowercase().replace('’', '\'')] = KNOWN_TYPED
        return out
    }

    /** [w]'s index in [sorted], or -1. */
    private fun exact(w: String): Int = lowerBound(w).takeIf { it < sorted.size && sorted[it] == w } ?: -1

    /** The first word in [sorted] that's not before [p]. */
    private fun lowerBound(p: String): Int {
        var lo = 0; var hi = sorted.size
        while (lo < hi) { val m = (lo + hi) ushr 1; if (sorted[m] < p) lo = m + 1 else hi = m }
        return lo
    }

    /** Whether [word] is a word: in the list, one you've typed, or your dictionary's. */
    @Synchronized fun known(word: String): Boolean {
        val w = word.lowercase().replace('’', '\'')
        return exact(w) >= 0 || typed.keys.any { it.equals(word, ignoreCase = true) } || extra().any { it.equals(word, ignoreCase = true) }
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

    @Synchronized fun save(): String = JSONObject(typed as Map<*, *>).put(KEPT_KEY, org.json.JSONArray(kept.sorted())).toString()

    @Synchronized fun load(json: String?) {
        typed.clear()
        kept.clear()
        startOdds = null
        runCatching {
            val o = JSONObject(json ?: return)
            for (k in o.keys()) if (k == KEPT_KEY) o.getJSONArray(k).let { a -> for (i in 0 until a.length()) kept += a.getString(i) } else typed[k] = o.getInt(k)
        }
    }

    companion object {
        const val MAX_TYPED = 1000

        /** Each time you've typed a word counts as much as a fairly common word (about "said"). */
        val FREQ_TYPED get() = WordSuggester.FREQ_TYPED

        /** A word's share of use from its 0-to-255 score: each 46 is about ten times as common. */
        fun weight(freq: Int): Double = Math.pow(10.0, freq / 46.0)
        /** The natural log of [weight]. */
        fun lnWeight(freq: Int): Float = (freq / 46.0 * Math.log(10.0)).toFloat()

        /** Typed this many times (or put back after a fix), a word is yours: never corrected. */
        const val KNOWN_TYPED = 2
        /** A word at least this common in the list is never corrected (below, it may be a misspelling). */
        val KNOWN_FREQ get() = WordSuggester.KNOWN_FREQ
        /** Rarer words than this aren't offered as corrections. */
        val MIN_FREQ get() = WordSuggester.MIN_FREQ
        /** How much a word's commonness counts (per natural log of its frequency) against a slip's cost. */
        val FREQ_WEIGHT get() = WordSuggester.FREQ_WEIGHT
        /** One letter's hit can't be given up by more than this (about a tap in the middle of the key beside it). */
        val MAX_LETTER_COST get() = WordSuggester.MAX_LETTER_COST
        /** Nor the word's hits in all, more than this. */
        val MAX_SLIP_COST get() = WordSuggester.MAX_SLIP_COST
        val SWAP_COST get() = WordSuggester.SWAP_COST
        val EXTRA_COST get() = WordSuggester.EXTRA_COST
        val MISSED_COST get() = WordSuggester.MISSED_COST
        /** With a language model: the likeliest this many corrections (by the taps) are weighed in context. */
        val LM_CANDIDATES get() = WordSuggester.LM_CANDIDATES
        /** How much the model's say counts (per natural log), against the taps' (whose costs are natural logs too). */
        const val LM_WEIGHT = 1.0f
        /** And how common a word is, a little (the model mostly knows that already). */
        val LM_FREQ_WEIGHT get() = WordSuggester.LM_FREQ_WEIGHT
        /** A real word gives way only to one this much likelier, taps and context together (about 20 times). */
        val WORD_LM_MARGIN get() = WordSuggester.WORD_LM_MARGIN
        /** A word rare in the list (often a misspelling, like "teh"), to one this much likelier. */
        const val LISTED_LM_MARGIN = 1.5f
        /** In what [save] writes: the words put back after a fix, beside the counts. */
        private const val KEPT_KEY = "\u0000kept"

        /** The best correction has to beat the next by this much. */
        val MARGIN get() = WordSuggester.MARGIN
        /** And a listed word, by this much. */
        const val LISTED_MARGIN = 2.0f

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
