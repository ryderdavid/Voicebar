package com.ryderdavid.voicebar.voice

/** Immutable range index. Prefix queries inspect logarithmic ranges, never the word corpus. */
internal class PrefixIndex(entries: Map<String, Double>) {
    private val words = entries.keys.sorted().toTypedArray()
    private val mass = DoubleArray(words.size + 1)
    private val scores = DoubleArray(words.size) { entries.getValue(words[it]) }
    private val base = Integer.highestOneBit(maxOf(1, words.size - 1)) * 2
    private val best = IntArray(base * 2) { -1 }
    init {
        for (i in words.indices) { mass[i + 1] = mass[i] + scores[i]; best[base + i] = i }
        for (i in base - 1 downTo 1) best[i] = better(best[i * 2], best[i * 2 + 1])
    }
    private fun better(a: Int, b: Int): Int = when {
        a < 0 -> b
        b < 0 -> a
        scores[a] >= scores[b] -> a
        else -> b
    }
    private fun bound(p: String): Int {
        var lo = 0; var hi = words.size
        while (lo < hi) { val m = (lo + hi) ushr 1; if (words[m] < p) lo = m + 1 else hi = m }
        return lo
    }
    private fun maximum(from: Int, until: Int): Int {
        var l = from + base; var r = until + base; var result = -1
        while (l < r) {
            if (l and 1 != 0) result = better(result, best[l++])
            if (r and 1 != 0) result = better(result, best[--r])
            l = l ushr 1; r = r ushr 1
        }
        return result
    }
    fun top(prefix: String, n: Int): List<String> {
        data class Range(val start: Int, val end: Int, val at: Int)
        val ranges = java.util.PriorityQueue<Range>(compareByDescending<Range> { scores[it.at] }.thenBy { it.at })
        fun add(a: Int, b: Int) { if (a < b) ranges += Range(a, b, maximum(a, b)) }
        // Exact matches are not completions.
        var start = bound(prefix)
        if (start < words.size && words[start] == prefix) start++
        add(start, bound(prefix + '\uffff'))
        val result = ArrayList<String>(n)
        while (ranges.isNotEmpty() && result.size < n) {
            val r = ranges.remove(); result += words[r.at]
            add(r.start, r.at); add(r.at + 1, r.end)
        }
        return result
    }
    /** Bounded edit-distance search through implicit trie ranges, without scanning the corpus.
     * Run on a worker. An exhausted budget returns nothing rather than an incomplete winner.
     */
    fun near(word: String, edits: Int = 2, firstFixed: Boolean = false, budget: Int = 12000): List<String> {
        if (word.length !in (if (edits == 1) 2 else 4)..24) return emptyList()
        val found = ArrayList<String>()
        var visited = 0
        var exhausted = false
        fun walk(prefix: String, lo: Int, hi: Int, previous: IntArray, older: IntArray?, last: Char?) {
            if (exhausted) return
            if (++visited > budget || found.size > 128) { exhausted = true; return }
            var at = lo
            if (at < hi && words[at].length == prefix.length) {
                if (previous[word.length] <= edits) found += words[at]
                at++
            }
            if (prefix.length >= word.length + edits) return
            while (at < hi && !exhausted) {
                val ch = words[at][prefix.length]
                val next = prefix + ch
                val end = minOf(hi, bound(next + '\uffff'))
                // a deeper search keeps the first letter: people seldom miss the first key
                if (firstFixed && prefix.isEmpty() && ch != word[0]) { at = end; continue }
                val row = IntArray(word.length + 1)
                row[0] = prefix.length + 1
                for (j in 1..word.length) {
                    row[j] = minOf(row[j - 1] + 1, previous[j] + 1,
                        previous[j - 1] + if (word[j - 1] == ch) 0 else 1)
                    if (older != null && j > 1 && ch == word[j - 2] && last == word[j - 1])
                        row[j] = minOf(row[j], older[j - 2] + 1)
                }
                if (row.minOrNull()!! <= edits) walk(next, at, end, row, previous, ch)
                at = end
            }
        }
        walk("", 0, words.size, IntArray(word.length + 1) { it }, null, null)
        return if (exhausted) emptyList() else found
    }

    /** The weight of [word] itself (0 when it isn't here). */
    fun exact(word: String): Double = bound(word).let { if (it < words.size && words[it] == word) scores[it] else 0.0 }

    /** The weight of every word starting with [prefix], [prefix] itself included. */
    fun prefixMass(prefix: String): Double = mass[bound(prefix + '\uffff')] - mass[bound(prefix)]

    fun nextMass(prefix: String): DoubleArray = DoubleArray(26) {
        val p = prefix + ('a' + it)
        mass[bound(p + '\uffff')] - mass[bound(p)]
    }
}
