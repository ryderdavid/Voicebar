package com.ryderdavid.voicebar.voice

import com.ryderdavid.voicebar.tuning.T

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

    // At a sentence start, a single following word cannot safely distinguish lexical alternatives
    // such as Were/Where or To/Too. Contractions get a separate, corroborated check instead.
    private val INITIAL_PAIRS = listOf(
        listOf("its", "it's"), listOf("were", "we're"), listOf("your", "you're"),
        listOf("their", "they're"), listOf("there", "they're"), listOf("whose", "who's"),
    )
    private fun initialConfusables(word: String): List<String> {
        val lower = word.lowercase().replace('’', '\'')
        return INITIAL_PAIRS.filter { lower in it }.flatten().distinct().filter { it != lower }
            .map { WordSuggester.caseLike(word, it) }
    }

    /**
     * A finished word waiting for the next one: [word] as it is in the field, [left] the text before
     * it (the word model's context), and for a swipe, the words it might have been with the
     * decoder's scores ([swipe], the typed word among them).
     */
    class Pending(val word: String, val left: String, val swipe: List<Pair<String, Double>>? = null) {
        val sentenceStart = !wordsBefore(left)
        val mixUps = if (sentenceStart) initialConfusables(word) else confusables(word)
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

    /** The same scoring path for the service and model-backed regression fixtures. */
    fun weigh(p: Pending, next: String, score: (String, List<String>) -> FloatArray?, swipeWeight: Double = 0.7): List<Weighed>? {
        val words = p.words
        val right = words.map { w -> score(p.left + w + " ", listOf(next))?.singleOrNull()?.toDouble() ?: return null }
        val prior = when {
            p.bySwipe -> words.map { p.swipe!!.toMap()[it] ?: return null }
            // There is no linguistic prefix to weigh. FUTO cannot score an empty one, and Smol's
            // BOS frequencies overwhelm the useful evidence (Its a, Were you). Compare the right
            // context only, with corroboration below, even after punctuation or a newline.
            p.sentenceStart -> List(words.size) { 0.0 }
            else -> score(p.left, words)?.takeIf { it.size == words.size }?.map { it.toDouble() } ?: return null
        }
        return words.mapIndexed { i, w -> Weighed(w, prior[i], right[i] * if (p.bySwipe) swipeWeight else 1.0) }
    }

    /**
     * Initial contractions need independent agreement: Smol alone overcorrects Were all/the and
     * FUTO alone overcorrects We're the. The caller loads the confirmer only if a change is proposed.
     * Without one (FUTO is the primary model), a larger margin keeps the fallback conservative.
     * Prose search checks request this corroboration even for words inside the sentence.
     */
    fun choose(p: Pending, next: String, score: (String, List<String>) -> FloatArray?,
               confirm: ((String, List<String>) -> FloatArray?)? = null, swipeWeight: Double = 0.7, corroborate: Boolean = false): String? {
        val weighed = weigh(p, next, score, swipeWeight) ?: return null
        if ((p.sentenceStart && !p.bySwipe) || corroborate) {
            val winner = decide(p.word, weighed, if (confirm == null) INITIAL_FALLBACK_MARGIN else MIXUP_MARGIN) ?: return null
            if (confirm == null) return winner
            val corroborated = weigh(p, next, confirm) ?: return null
            return winner.takeIf { decide(p.word, corroborated, INITIAL_CONFIRM_MARGIN) == winner }
        }
        return decide(p.word, weighed, if (p.bySwipe) SWIPE_MARGIN else MIXUP_MARGIN)
    }

    /**
     * The word that should replace [current], or null to leave it: the best of [weighed] when it
     * beats [current] by [margin] (natural-log units).
     */
    fun decide(current: String, weighed: List<Weighed>, margin: Double): String? {
        val now = weighed.firstOrNull { it.word == current } ?: return null
        if (!now.total.isFinite()) return null
        val best = weighed.filter { it.total.isFinite() }.maxByOrNull { it.total } ?: return null
        if (best.word == current || best.total - now.total < margin) return null
        return best.word
    }

    /**
     * Whether the field still reads [expected] up to the cursor ([now], the text before it), the next
     * word perhaps followed by a space or a punctuation mark (and a space); what follows it, or null
     * when it doesn't read that way.
     */
    fun trailing(now: String, expected: String, followingWords: Boolean = false): String? {
        if (now.endsWith(expected)) return ""
        if (followingWords) {
            // An initial check may finish after typing has continued. Preserve that text, provided
            // the checked next word is still whole ("on the", not "on" on the way to "only").
            val at = now.lastIndexOf(expected)
            if (at < 0) return null
            val tail = now.substring(at + expected.length)
            return tail.takeIf { it.firstOrNull()?.let { c -> c.isWhitespace() || c in ".,?!;:" } == true }
        }
        return TRAILS.firstOrNull { now.endsWith(expected + it) }
    }
    private val TRAILS = listOf(" ") + ".,?!;:".flatMap { listOf("$it", "$it ") }

    /** A swipe is weighed against this many of its other words. */
    val SWIPE_ALTERNATIVES get() = T.swipeAlternatives.v
    /** A swiped word gives way to another the word after favors by this much (its score already weighs the words before). */
    val SWIPE_MARGIN get() = T.swipeMargin.v.toDouble()
    /**
     * A typed word gives way to its mix-up only when this much likelier (about 7 times): it was typed
     * on purpose. Checked with SmolLM2 on sample sentences: no correct mix-up word mid-sentence came
     * within this of being changed, and most wrong ones were well past it.
     */
    val MIXUP_MARGIN get() = T.contextMixupMargin.v.toDouble()
    val INITIAL_CONFIRM_MARGIN get() = T.contextInitialConfirmMargin.v.toDouble()
    val INITIAL_FALLBACK_MARGIN get() = T.contextInitialFallbackMargin.v.toDouble()
}
