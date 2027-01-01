package com.ryderdavid.voicebar.voice

/**
 * What a cleanup added that nobody said (voicebar-qojk). [CleanupGuard] finds words a reply lost and
 * [ContextSwapGuard] words it took from the screen; this finds a detail the model made up.
 *
 * What was said and the reply are aligned in order, and each stretch of the reply that isn't what was
 * said is judged by itself. Fine: words said elsewhere in the dictation, a small joining word or two,
 * a replacement that sounds like what was said, and one no longer than what it replaces (a misheard
 * word put right). A number always needs a number, or a word that stands for one, in the same place.
 * Pure, so it can be tested.
 */
object CleanupAdditions {
    private val WORD = Regex("""</?[a-z_]+>|[\p{L}\p{N}]+(?:['’][\p{L}\p{N}]+)*""")
    private val FILLERS = setOf("um", "umm", "uh", "uhh", "er", "erm", "hmm", "mm", "ah")
    /** Joining words a cleanup may put in to make a sentence whole. None that changes its meaning: no "not", no "never". */
    private val JOINING = setOf(
        "a", "an", "the", "i", "i'm", "i'll", "i've", "i'd", "it", "it's", "its", "is", "are", "am", "was", "were", "be", "been",
        "to", "of", "in", "on", "at", "for", "with", "by", "from", "as", "and", "or", "but", "so", "that", "than", "then", "if",
        "you", "we", "my", "your", "this", "there", "do", "did", "does", "have", "has", "had", "will", "would", "who", "which", "when",
    )
    const val MAX_JOINING = 2
    private val SPOKEN_OUT = mapOf("gonna" to "going to", "wanna" to "want to", "gotta" to "got to", "kinda" to "kind of", "sorta" to "sort of",
        "lemme" to "let me", "gimme" to "give me", "dunno" to "don't know", "outta" to "out of", "cause" to "because")

    private const val UNITS = "one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|thirteen|fourteen|fifteen|sixteen|" +
        "seventeen|eighteen|nineteen|twenty|thirty|forty|fifty|sixty|seventy|eighty|ninety|hundred|thousand|million|billion"
    private val NUMBER = Regex("$UNITS|.*\\p{N}.*")
    /** What may be written as digits: numbers, ordinals, words that stand for one, and how recognition mishears them. */
    private val STANDS_FOR_NUMBER = Regex("(?:$UNITS)(?:s|th|st|nd|rd)?|.*\\p{N}.*|zero|oh|first|second|third|fifth|eighth|ninth|twelfth|" +
        "twentieth|thirtieth|fortieth|fiftieth|half|quarter|noon|midnight|dozen|couple|pair|single|double|triple|once|twice|point|" +
        "to|too|for|won|ate|tree|free")

    private const val MAX_WORDS = 2500
    private val MISHEARD = Regex("""^- "(.+)" → "(.+)"$""", RegexOption.MULTILINE)

    private fun words(s: String) = WORD.findAll(s).map { it.value }.filterNot { it.startsWith('<') }
        .map { it.lowercase().replace('’', '\'') }.filterNot { it in FILLERS }.toList()

    /**
     * The words [result] adds to [cleaned] and [raw], for the log, or null when it adds nothing that matters.
     * [dictionary] is the prompt's dictionary section: a term may be longer than the words it's misheard as.
     */
    fun find(result: String, cleaned: String, raw: String, dictionary: String = "", rewording: Boolean = false): String? {
        val source = words("$cleaned $raw")
        val reply = words(result)
        if (source.isEmpty() || reply.isEmpty() || source.size > MAX_WORDS || reply.size > MAX_WORDS) return null
        val said = source.toHashSet()
        for (w in source) SPOKEN_OUT[w]?.let { said += it.split(' ') }
        val flat = " " + source.joinToString(" ") + " "
        for (m in MISHEARD.findAll(dictionary))
            if (flat.contains(" " + words(m.groupValues[1]).joinToString(" ") + " ")) said += words(m.groupValues[2])

        var at = 0
        var from = 0
        for ((i, j) in pairs(source, reply) + (source.size to reply.size)) {
            val heard = source.subList(at, i)
            val wrote = reply.subList(from, j)
            at = i + 1; from = j + 1
            if (wrote.isNotEmpty() && added(heard, wrote, said, rewording)) return wrote.joinToString(" ")
        }
        return null
    }

    private fun added(heard: List<String>, wrote: List<String>, said: Set<String>, rewording: Boolean): Boolean {
        // "00" of "three o'clock" as 3:00 says nothing new
        val numbers = wrote.filter { NUMBER.matches(it) && it !in said && it != "00" }
        // "one" is as often a plain word as a number
        if (numbers.any { it != "one" } && heard.none { STANDS_FOR_NUMBER.matches(it) }) return true
        if (rewording) return false
        val new = wrote.filter { it !in said && it !in numbers && it != "00" }
        if (new.isEmpty()) return false
        if (wrote.size <= heard.size) return false
        if (heard.isNotEmpty() && ContextSwapGuard.soundAlike(key(heard), key(wrote))) return false
        return new.any { it !in JOINING } || new.size > MAX_JOINING
    }

    private fun key(words: List<String>) = words.joinToString("").replace("'", "")

    /** The words the two have in common, in order (longest common subsequence). */
    private fun pairs(a: List<String>, b: List<String>): List<Pair<Int, Int>> {
        val lcs = Array(a.size + 1) { IntArray(b.size + 1) }
        for (i in a.indices.reversed()) for (j in b.indices.reversed())
            lcs[i][j] = if (a[i] == b[j]) lcs[i + 1][j + 1] + 1 else maxOf(lcs[i + 1][j], lcs[i][j + 1])
        val out = ArrayList<Pair<Int, Int>>()
        var i = 0
        var j = 0
        while (i < a.size && j < b.size) when {
            a[i] == b[j] -> out += i++ to j++
            lcs[i + 1][j] >= lcs[i][j + 1] -> i++
            else -> j++
        }
        return out
    }

    /** How many words the two have in common, in order, whatever their case. */
    internal fun shared(a: String, b: String): Triple<Int, Int, Int> {
        val x = words(a); val y = words(b)
        return Triple(pairs(x, y).size, x.size, y.size)
    }
}
