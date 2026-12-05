package com.ryderdavid.voicebar

/**
 * voicebar-bw3: with "Correct only as you type", a word that isn't in the dictionary is underlined in
 * red rather than changed behind you. This works out which words to underline and which to clear;
 * [VoicebarService] puts the underline in (a misspelled SuggestionSpan, drawn by the app's field).
 */
object MisspellMarks {
    /** How far back from the cursor words are looked at. */
    const val WINDOW = 400

    private val word = Regex("\\p{L}+(?:['’]\\p{L}+)*")

    /** What to change: [mark] gets an underline, [clear] loses one (ranges in the text before the cursor). */
    data class Plan(val mark: List<IntRange>, val clear: List<IntRange>) {
        val empty get() = mark.isEmpty() && clear.isEmpty()
    }

    /**
     * [before] is the text before the cursor and [after] the text after it. [marked] says whether a
     * word (its range in [before]) has an underline now; [doubtful] whether a word belongs underlined
     * ([wordDoubtful] is the usual test). The word the cursor is in or at the end of may still be
     * being typed: it isn't underlined yet, though an underline on it is cleared once it's a word.
     * [styled]: a word under the app's own formatting (bold, a link) is left alone.
     */
    fun plan(before: String, after: String, marked: (IntRange) -> Boolean, doubtful: (String, IntRange) -> Boolean,
             styled: (IntRange) -> Boolean = { false }): Plan {
        val mark = ArrayList<IntRange>(); val clear = ArrayList<IntRange>()
        val continues = after.firstOrNull()?.let { it.isLetter() || it == '\'' || it == '’' } == true
        for (m in word.findAll(before)) {
            val r = m.range
            val atCursor = r.last == before.lastIndex
            // a word running on past the cursor isn't whole here: leave it until the cursor moves off
            if (atCursor && continues) continue
            if (styled(r)) continue
            val isMarked = marked(r)
            val bad = doubtful(m.value, r)
            when {
                bad && !isMarked && !atCursor -> mark += r
                !bad && isMarked -> clear += r
            }
        }
        return Plan(mark, clear)
    }

    /**
     * A word worth underlining: not one [known] knows, two letters or more, not in capitals (an
     * abbreviation), and not capitalized mid-sentence (a name). [at] is where it starts in [text].
     */
    fun wordDoubtful(w: String, text: String, at: Int, known: (String) -> Boolean): Boolean {
        if (w.length < 2 || known(w)) return false
        if (w.count { it.isUpperCase() } > 1) return false
        if (w[0].isUpperCase()) {
            val previous = text.substring(0, at).trimEnd().lastOrNull()
            if (previous != null && previous !in ".!?\n") return false
        }
        return true
    }

    /**
     * Fixes for [w] from [candidates] (dictionary words near it, most used first): the fewest edits
     * first, most used among equals, written in [w]'s case.
     */
    fun fixes(w: String, candidates: List<String>, n: Int = 3): List<String> {
        val lower = w.lowercase()
        return candidates.asSequence().filter { it.lowercase() != lower }
            .withIndex().sortedWith(compareBy({ distance(lower, it.value.lowercase()) }, { it.index }))
            .map { it.value }.map { caseLike(w, it) }.distinct().take(n).toList()
    }

    private fun caseLike(typed: String, word: String) =
        if (typed.firstOrNull()?.isUpperCase() == true) word.replaceFirstChar { it.uppercase() } else word

    /** Edits from [a] to [b]: a letter added, dropped or changed, or two side by side swapped. */
    internal fun distance(a: String, b: String): Int {
        val d = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) d[i][0] = i
        for (j in 0..b.length) d[0][j] = j
        for (i in 1..a.length) for (j in 1..b.length) {
            val cost = if (a[i - 1] == b[j - 1]) 0 else 1
            d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + cost)
            if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) d[i][j] = minOf(d[i][j], d[i - 2][j - 2] + 1)
        }
        return d[a.length][b.length]
    }
}
