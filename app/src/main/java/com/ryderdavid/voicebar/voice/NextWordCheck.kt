package com.ryderdavid.voicebar.voice

/**
 * A finished word looked at again once the next word is in, with the words on both sides: what
 * tells "its a good day" (it's) from "its own way" (its), or a swipe's "wires" from "words" in
 * "the most likely words". Most of these can't be decided from the words before alone; the word
 * after settles them. Kept pure so it can be tested; the service asks the word model for the
 * scores and makes the change.
 */
object NextWordCheck {
    /** Words easily typed or swiped for each other, whose meaning shows in the words around them. */
    val SETS: List<List<String>> = listOf(
        listOf("its", "it's"), listOf("were", "we're", "where"), listOf("their", "there", "they're"),
        listOf("your", "you're"), listOf("then", "than"), listOf("to", "too"), listOf("whose", "who's"),
        listOf("lose", "loose"), listOf("hear", "here"), listOf("weather", "whether"), listOf("quite", "quiet"),
        listOf("affect", "effect"), listOf("accept", "except"), listOf("past", "passed"), listOf("advice", "advise"),
        listOf("breath", "breathe"), listOf("of", "off"), listOf("know", "no"), listOf("wear", "where", "were"),
    )

    private val BY_WORD: Map<String, List<String>> = HashMap<String, MutableSet<String>>().apply {
        for (set in SETS) for (w in set) getOrPut(w) { LinkedHashSet() }.addAll(set - w)
    }.mapValues { it.value.toList() }

    /** The words [word] is easily mixed up with, in its case; empty when it's in no set. */
    fun confusables(word: String): List<String> =
        BY_WORD[word.lowercase().replace('’', '\'')]?.map { WordSuggester.caseLike(word, it) }.orEmpty()

    /**
     * A finished word waiting for the next one: [word] as it is in the field, [left] the text before
     * it (the word model's context), and for a swipe, the words it might have been with the
     * decoder's scores ([swipe], the typed word among them).
     */
    class Pending(val word: String, val left: String, val swipe: List<Pair<String, Double>>? = null) {
        /** Its mix-ups, weighed only with words before it in its sentence: at a sentence's start the model can't tell. */
        val mixUps = if (wordsBefore(left)) confusables(word) else emptyList()
        /** Whether there's anything to weigh it against. */
        val open get() = mixUps.isNotEmpty() || (swipe?.size ?: 0) > 1
        /** A swipe weighed among its other words; a word in a set of mix-ups, among those. */
        val bySwipe get() = mixUps.isEmpty() && swipe != null

        /** The words to weigh, the one in the field first. */
        val words: List<String> get() = if (bySwipe) listOf(word) + swipe!!.map { it.first }.filter { it != word }.take(SWIPE_ALTERNATIVES) else listOf(word) + mixUps

        /** The field's text when [next] has followed it with a space between ([space] after it too, or not). */
        fun expected(next: String) = "$left$word $next"
    }

    /** Whether the sentence [left] ends in has a word in it yet. */
    fun wordsBefore(left: String): Boolean {
        val start = left.indexOfLast { it == '.' || it == '?' || it == '!' || it == '\n' } + 1
        return left.substring(start).any { it.isLetter() }
    }

    /** A word weighed: how well it fits what came before ([prior]) and the word after it ([right]). */
    class Weighed(val word: String, val prior: Double, val right: Double) {
        val total get() = prior + right
    }

    /**
     * The word that should replace [current], or null to leave it: the best of [weighed] when it
     * beats [current] by [margin] (natural-log units).
     */
    fun decide(current: String, weighed: List<Weighed>, margin: Double): String? {
        val now = weighed.firstOrNull { it.word == current } ?: return null
        val best = weighed.maxByOrNull { it.total } ?: return null
        if (best.word == current || best.total - now.total < margin) return null
        return best.word
    }

    /**
     * Whether the field still reads [expected] up to the cursor ([now], the text before it), the next
     * word perhaps followed by a space or a punctuation mark (and a space); what follows it, or null
     * when it doesn't read that way.
     */
    fun trailing(now: String, expected: String): String? {
        if (now.endsWith(expected)) return ""
        return TRAILS.firstOrNull { now.endsWith(expected + it) }
    }
    private val TRAILS = listOf(" ") + ".,?!;:".flatMap { listOf("$it", "$it ") }

    /** A swipe is weighed against this many of its other words. */
    const val SWIPE_ALTERNATIVES = 4
    /** A swiped word gives way to another the word after favors by this much (its score already weighs the words before). */
    const val SWIPE_MARGIN = 1.0
    /**
     * A typed word gives way to its mix-up only when this much likelier (about 7 times): it was typed
     * on purpose. Checked with SmolLM2 on sample sentences: no correct mix-up word mid-sentence came
     * within this of being changed, and most wrong ones were well past it.
     */
    const val MIXUP_MARGIN = 2.0
}
