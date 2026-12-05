package com.ryderdavid.voicebar.voice

/**
 * voicebar-c6c: the screen and the field's text are there so the cleanup can spell a name the way it
 * appears, or fix a name speech recognition turned into ordinary words ("fast snail" for Fastmail).
 * They aren't a licence to trade a word that was heard right for another word in view: said "den"
 * with "garage" on screen, and the reply said "garage".
 *
 * This puts the spoken words back wherever a reply replaced them with a word taken from that context
 * (on screen or in the field, not said) that doesn't sound like them. A replacement that sounds like
 * what was said (Sean → Shawn, "get hub" → GitHub) is a mishearing fixed and stays; so do spoken
 * corrections ("garage, no wait, den"), everyday words and digits. Pure, so it can be tested.
 */
object ContextSwapGuard {
    private class Token(val text: String, val start: Int, val end: Int) {
        val key = text.lowercase().replace('’', '\'')
    }

    data class Kept(val text: String, val undone: List<Pair<String, String>>)

    private val WORD = Regex("""</?[a-z_]+>|[\p{L}\p{N}]+(?:['’][\p{L}\p{N}]+)*""")
    private val FILLERS = setOf("um", "umm", "uh", "uhh", "er", "erm", "hmm", "mm", "ah")
    private val SPOKEN_MARKS = setOf("comma", "period", "colon", "semicolon")
    private val CORRECTION_WORDS = setOf("no", "wait", "sorry", "mean", "actually", "scratch", "rephrase", "rather",
        "make", "strike", "delete", "never", "mind", "correction")

    /** The most a swap may span, either side: a name heard as a few words, not a rewritten phrase. */
    const val MAX_GAP = 3
    /** How different (edits per letter) a replacement may be and still count as the same sound. */
    const val SOUND_ALIKE = 0.6

    private fun tokens(s: String) = WORD.findAll(s).filterNot { it.value.startsWith('<') }
        .map { Token(it.value, it.range.first, it.range.last + 1) }.toList()

    private fun spoken(s: String) = tokens(s).filter { it.key !in FILLERS && it.key !in SPOKEN_MARKS }

    /**
     * [result] with every unexplained context swap undone, and what was undone (taken, spoken).
     * [cleaned] and [raw] are what the cleanup was given; [context] is the screen's and the field's text.
     */
    fun keep(result: String, cleaned: String, raw: String, context: String): Kept {
        val contextWords = tokens(context).map { it.key }
            .filter { w -> w.length >= 3 && w.any { it.isLetter() } && w !in ScreenContext.COMMON }.toHashSet()
        if (contextWords.isEmpty()) return Kept(result, emptyList())
        val source = spoken("$cleaned $raw")
        val reply = tokens(result)
        if (source.isEmpty() || reply.isEmpty() || source.size > 2500 || reply.size > 2500) return Kept(result, emptyList())

        // matched pairs, in order, from the longest common subsequence
        val n = source.size
        val m = reply.size
        val lcs = Array(n + 1) { IntArray(m + 1) }
        for (i in n - 1 downTo 0) for (j in m - 1 downTo 0)
            lcs[i][j] = if (source[i].key == reply[j].key) lcs[i + 1][j + 1] + 1 else maxOf(lcs[i + 1][j], lcs[i][j + 1])
        val pairs = ArrayList<Pair<Int, Int>>()
        var i = 0
        var j = 0
        while (i < n && j < m) when {
            source[i].key == reply[j].key -> { pairs += i to j; i++; j++ }
            lcs[i + 1][j] >= lcs[i][j + 1] -> i++
            else -> j++
        }
        pairs += n to m

        val sourceText = "$cleaned $raw"
        val edits = ArrayList<Triple<Int, Int, String>>()
        val undone = ArrayList<Pair<String, String>>()
        var pi = -1
        var pj = -1
        for ((qi, qj) in pairs) {
            val s = source.subList(pi + 1, qi)
            val r = reply.subList(pj + 1, qj)
            pi = qi; pj = qj
            if (s.isEmpty() || r.isEmpty() || s.size > MAX_GAP || r.size > MAX_GAP) continue
            if (s.any { it.key in CORRECTION_WORDS }) continue
            val spokenKeys = s.map { it.key }.toSet()
            if (r.none { it.key in contextWords && it.key !in spokenKeys }) continue
            if (soundAlike(s.joinToString("") { it.key }, r.joinToString("") { it.key })) continue
            val start = r.first().start
            val words = s.mapIndexed { k, t -> if (k == 0) cased(t, sourceText, start, result) else t.text }
            edits += Triple(start, r.last().end, words.joinToString(" "))
            undone += r.joinToString(" ") { it.text } to s.joinToString(" ") { it.text }
        }
        if (edits.isEmpty()) return Kept(result, emptyList())
        val out = StringBuilder(result)
        for ((a, b, w) in edits.asReversed()) out.replace(a, b, w)
        return Kept(out.toString(), undone)
    }

    /** Edits per letter of the longer, within [SOUND_ALIKE]: the same sound, spelled or split another way. */
    fun soundAlike(a: String, b: String): Boolean =
        ContextTypingCheck.distance(a, b).toDouble() / maxOf(a.length, b.length, 1) <= SOUND_ALIKE

    private fun sentenceStart(text: String, at: Int): Boolean {
        val before = text.substring(0, at).trimEnd()
        return before.isEmpty() || before.last() in ".!?\n"
    }

    /** The spoken word, capitalized as the reply's place for it needs. */
    private fun cased(t: Token, sourceText: String, at: Int, result: String): String {
        val w = t.text
        if (sentenceStart(result, at)) return w.replaceFirstChar { it.uppercaseChar() }
        // capitalized only because recognition started a sentence there: lowercase mid-sentence
        val plainCap = w.first().isUpperCase() && w.drop(1).none { it.isUpperCase() } && w != "I"
        return if (plainCap && sentenceStart(sourceText, t.start)) w.replaceFirstChar { it.lowercaseChar() } else w
    }
}
