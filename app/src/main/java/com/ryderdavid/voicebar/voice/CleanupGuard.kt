package com.ryderdavid.voicebar.voice

import com.ryderdavid.voicebar.tuning.T

/**
 * Whether a cleanup kept what was said (voicebar-16o). A cleanup may fix punctuation, drop fillers,
 * false starts and a few stray words, fix a misheard name, and apply a spoken correction; it may not
 * lose a sentence. A reply that leaves out more of the speaker's words than those edits explain is
 * rejected, whatever its length, so the dictation goes in as heard instead.
 *
 * Words are compared in order (longest common subsequence), case and punctuation aside. Allowed to go
 * missing: [base] words for any dictation; up to [WINDOW] words just before each spoken correction
 * (\"no wait\", \"scratch that\", \"actually\"…), at most [CORRECTION_CAP] in all, so a correction word never
 * licenses dropping a paragraph; and number words written as digits. Pure, so it can be tested.
 */
object CleanupGuard {
    private val WORD = Regex("""</?[a-z_]+>|[\p{L}\p{N}]+(?:['’][\p{L}\p{N}]+)*""")
    private val FILLERS = setOf("um", "umm", "uh", "uhh", "er", "erm", "hmm", "mm", "ah")
    /** Spoken punctuation, which becomes a mark rather than a word. */
    private val SPOKEN = listOf(
        listOf("question", "mark"), listOf("exclamation", "mark"), listOf("exclamation", "point"), listOf("new", "line"),
        listOf("new", "paragraph"), listOf("full", "stop"), listOf("comma"), listOf("period"), listOf("colon"), listOf("semicolon"),
    )
    /** The spoken corrections the cleanup is told to apply (see [ClaudeCleanupRequest.SYSTEM]). */
    private val CORRECTIONS = listOf(
        "no wait", "wait no", "or sorry", "sorry", "i mean", "actually", "scratch that", "let me rephrase", "rather",
        "make that", "strike that", "delete that", "never mind", "correction",
    ).map { it.split(' ') }
    private val NUMBERS = setOf(
        "zero", "oh", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve",
        "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen", "twenty", "thirty", "forty",
        "fifty", "sixty", "seventy", "eighty", "ninety", "hundred", "thousand", "million", "billion", "point", "percent",
        "dollars", "dollar", "first", "second", "third", "fourth", "fifth",
    )

    /** Words before a spoken correction it may replace. */
    val WINDOW get() = T.cleanupCorrectionWindow.v
    /** All the words spoken corrections may account for, together. */
    val CORRECTION_CAP get() = T.cleanupCorrectionCap.v
    /** Past this many words each, the order-aware comparison is skipped for a looser count (cost). */
    private const val MAX_WORDS = 2500

    /** Whether an add-on that rewords what was said is on (Extensions.cleanupInstructions); set once by the app. */
    @Volatile var rewording: () -> Boolean = { false }
    /** With rewording on: the share of the words (%) that may differ, if the reply keeps at least [REWORD_MIN_LENGTH] % of the length. */
    private const val REWORD_SHARE = 60
    private const val REWORD_MIN_LENGTH = 60

    /** Words any cleanup may drop without a reason we can see: fillers, false starts, a stray word or two. */
    fun base(words: Int) = T.cleanupDropBase.v + words * T.cleanupDropPer100.v / 100

    private fun tokens(s: String) = WORD.findAll(s).map { it.value }.filterNot { it.startsWith('<') }
        .map { it.lowercase().replace('’', '\'') }.toList()

    /** What was said, as words to account for: fillers and spoken punctuation left out. */
    private fun spoken(s: String): List<String> {
        val all = tokens(s)
        val out = ArrayList<String>(all.size)
        var i = 0
        while (i < all.size) {
            val mark = SPOKEN.firstOrNull { m -> m.indices.all { i + it < all.size && all[i + it] == m[it] } }
            when {
                mark != null -> i += mark.size
                all[i] in FILLERS -> i++
                else -> { out += all[i]; i++ }
            }
        }
        return out
    }

    /**
     * Why [result] can't stand for [cleaned] (already cleaned at a pause) followed by [raw] (the words
     * since), or null when it can. [cleaned] and [raw] are what the cleanup was given.
     */
    fun problem(result: String, cleaned: String, raw: String): String? {
        val source = spoken("$cleaned $raw")
        if (source.isEmpty()) return null
        val reply = tokens(result)
        val matched = BooleanArray(source.size)
        val used = BooleanArray(reply.size)
        if (source.size <= MAX_WORDS && reply.size <= MAX_WORDS) align(source, reply, matched, used)
        else {
            val left = reply.groupingBy { it }.eachCount().toMutableMap()
            source.forEachIndexed { i, w -> val n = left[w] ?: 0; if (n > 0) { left[w] = n - 1; matched[i] = true } }
            reply.indices.forEach { used[it] = true } // no merging below for so long a text
        }
        joinSplit(source, reply, matched, used)

        val missing = source.indices.filterNot { matched[it] }
        if (missing.isEmpty()) return null
        // the words a spoken correction may stand in for: the correction itself and the few words before it
        val excusable = BooleanArray(source.size)
        for (i in source.indices) {
            val c = CORRECTIONS.firstOrNull { m -> m.indices.all { i + it < source.size && source[i + it] == m[it] } } ?: continue
            for (j in maxOf(0, i - WINDOW) until minOf(source.size, i + c.size)) excusable[j] = true
        }
        val digits = result.count { it.isDigit() } - "$cleaned $raw".count { it.isDigit() }
        var corrections = 0
        var numbers = 0
        var unexplained = 0
        for (i in missing) when {
            source[i] in NUMBERS && numbers < digits -> numbers++
            excusable[i] && corrections < CORRECTION_CAP -> corrections++
            else -> unexplained++
        }
        // an add-on that asks for rewording (second-language polish) replaces words on purpose: as long as
        // the reply is still about as long as what was said, most of the words may differ
        val reworded = runCatching { rewording() }.getOrDefault(false) && reply.size * 100 >= source.size * REWORD_MIN_LENGTH
        val allowed = if (reworded) maxOf(base(source.size), source.size * REWORD_SHARE / 100) else base(source.size)
        return if (unexplained <= allowed) null
        else "left out $unexplained of your ${source.size} words"
    }

    /** Longest common subsequence of the two word lists: [matched] and [used] mark the words it pairs. */
    private fun align(a: List<String>, b: List<String>, matched: BooleanArray, used: BooleanArray) {
        val n = a.size
        val m = b.size
        val lcs = Array(n + 1) { IntArray(m + 1) }
        for (i in n - 1 downTo 0) for (j in m - 1 downTo 0)
            lcs[i][j] = if (a[i] == b[j]) lcs[i + 1][j + 1] + 1 else maxOf(lcs[i + 1][j], lcs[i][j + 1])
        var i = 0
        var j = 0
        while (i < n && j < m) when {
            a[i] == b[j] -> { matched[i] = true; used[j] = true; i++; j++ }
            lcs[i + 1][j] >= lcs[i][j + 1] -> i++
            else -> j++
        }
    }

    /** A word the cleanup joined (\"e mail\" → \"email\") or split (\"fastmail\" → \"fast mail\") still counts. */
    private fun joinSplit(source: List<String>, reply: List<String>, matched: BooleanArray, used: BooleanArray) {
        val loose = HashMap<String, Int>()
        reply.indices.filterNot { used[it] }.forEach { loose[reply[it]] = (loose[reply[it]] ?: 0) + 1 }
        for (j in 0 until reply.size - 1) if (!used[j] && !used[j + 1]) {
            val k = reply[j] + reply[j + 1]
            loose[k] = (loose[k] ?: 0) + 1
        }
        fun take(w: String): Boolean { val n = loose[w] ?: 0; if (n == 0) return false; loose[w] = n - 1; return true }
        var i = 0
        while (i < source.size) {
            if (!matched[i] && i + 1 < source.size && !matched[i + 1] && take(source[i] + source[i + 1])) {
                matched[i] = true; matched[i + 1] = true; i += 2; continue
            }
            if (!matched[i] && take(source[i])) matched[i] = true
            i++
        }
    }
}
