package com.ryderdavid.voicebar.voice

/** Bounded word substitutions, never a generative rewrite. Called only by the model's worker. */
object ContextTypingCheck {
    data class Target(val before: String, val start: Int, val end: Int, val right: List<String>,
                      val sentenceInitial: Boolean = false, val rightStarts: List<Int> = emptyList(), val contextKeyOverride: String? = null) {
        val word get() = before.substring(start, end)
        val left get() = before.substring(0, start)
        val after get() = before.substring(end)
        val key get() = left.takeLast(64) + "|" + word.lowercase()
        val checkKey get() = contextKeyOverride ?: "$key|$word|${right.joinToString(" ")}"
        val name get() = word.any { it.isUpperCase() } &&
            !(sentenceInitial && word.drop(1).none(Char::isUpperCase)) && word != "I"
        fun context(candidate: String, following: Int): String = if (rightStarts.size == right.size)
            left + candidate + before.substring(end, rightStarts[following])
        else left + candidate + " " + right.take(following).joinToString("", postfix = "") { "$it " }
    }
    data class Proposal(val target: Target, val replacement: String)
    private val token = Regex("[A-Za-z]+(?:['’][A-Za-z]+)?")
    private val shortFunctions = setOf("is", "as", "at", "be", "by", "in", "it", "of", "on", "or", "to", "an", "if")
    private val contractionBases = setOf("i", "you", "he", "she", "it", "we", "they", "what", "who", "where", "how", "that", "there", "here")
    private val contractionSuffixes = listOf("'s", "'re", "'ve", "'ll", "'d", "'m")
    private val confusions = listOf(
        setOf("your", "you're"), setOf("their", "there", "they're"), setOf("its", "it's"),
        setOf("were", "we're"), setOf("well", "we'll"), setOf("ill", "i'll"),
        setOf("then", "than"), setOf("to", "too", "two"), setOf("loose", "lose"),
        setOf("affect", "effect"), setOf("accept", "except"), setOf("weather", "whether"),
        setOf("principal", "principle"), setOf("form", "from"), setOf("quiet", "quite"),
    )
    fun grammaticalAlternatives(word: String): List<String> {
        val w = word.lowercase().replace('’', '\'')
        return shortAlternatives(w) + (if (w in contractionBases) contractionSuffixes.map { w + it } else emptyList()) +
            confusions.filter { w in it }.flatMap { it }.filter { it != w }
    }

    /** Grammatical substitutions between short function words need not resemble a spelling slip. */
    fun shortAlternatives(word: String): List<String> =
        if (word in shortFunctions) shortFunctions.filter { it != word } else emptyList()

    fun candidateFits(word: String, candidate: String): Boolean {
        val d = distance(word, candidate)
        return d <= (if (word.length >= 6) 2 else 1) ||
            (word in shortFunctions && candidate in shortFunctions && d <= 2) ||
            (candidate.lowercase() in grammaticalAlternatives(word) && word.drop(1).none(Char::isUpperCase))
    }

    private val nonWhitespace = Regex("\\S+")
    private val dottedWord = Regex("[\\p{L}\\p{N}]\\.[\\p{L}]")

    /** Ordinary prose may surround literal text; protected spans never become correction targets. */
    private fun protectedText(text: String): BooleanArray {
        val protected = BooleanArray(text.length)
        fun mark(from: Int, until: Int) { for (i in from until until) protected[i] = true }
        var quoteStart = -1
        var close = '\u0000'
        for (i in text.indices) {
            val c = text[i]
            if (quoteStart >= 0) {
                if (c == close || (close == '\'' && c == '’')) { mark(quoteStart, i + 1); quoteStart = -1 }
            } else if (c in "\"“`" || (c in "'‘" && text.getOrNull(i - 1)?.isLetter() != true)) {
                quoteStart = i
                close = when (c) { '“' -> '”'; '‘' -> '’'; else -> c }
            }
        }
        if (quoteStart >= 0) mark(quoteStart, text.length)
        for (m in nonWhitespace.findAll(text)) {
            val w = m.value.trimEnd('.', ',', '!', '?', ';', ':')
            if (w.any { it in "/\\@_=<>|{}[]#" } || ':' in w ||
                dottedWord.containsMatchIn(w) ||
                (w.any(Char::isLetter) && w.any(Char::isDigit))) mark(m.range.first, m.range.last + 1)
        }
        return protected
    }

    fun protectedSpan(text: String, start: Int, end: Int): Boolean {
        val mask = protectedText(text)
        if (start !in 0..text.length || end !in start..text.length) return true
        return (start until end).any { mask[it] } || (start == end && (mask.getOrNull(start) == true || mask.getOrNull(start - 1) == true))
    }

    /** Scan a bounded tail across sentence boundaries. Final unfinished words are evidence only
     * when recognizable; no sentence borrows following words from the next sentence.
     */
    fun targets(before: String, known: ((String) -> Boolean)? = null, startsMidText: Boolean = false): List<Target> {
        if (before.length > 400) return emptyList()
        val protected = protectedText(before)
        val segments = ArrayList<IntRange>()
        var start = 0
        for (i in before.indices) if (!protected[i] && before[i] in ".?!\n;:") {
            if (i > start) segments += start until i
            start = i + 1
        }
        if (start < before.length) segments += start until before.length
        val result = ArrayList<Target>()
        val words = Regex("[\\p{L}]+(?:['’][\\p{L}]+)?")
        for (segment in segments) {
            val found = words.findAll(before, segment.first).takeWhile { it.range.last <= segment.last }.toList()
            fun complete(m: MatchResult) = m.range.last + 1 < before.length && !before[m.range.last + 1].isLetter()
            fun guarded(m: MatchResult) = m.range.any { protected[it] }
            if (found.size < 2) continue
            for (i in 0 until found.lastIndex) {
                val m = found[i]
                if (!complete(m) || guarded(m) || !token.matches(m.value)) continue
                if (m.value.length > 1 && m.value.all(Char::isUpperCase)) continue
                if (startsMidText && segment.first == 0 && i == 0) continue
                val initial = i == 0 && before.substring(segment.first, m.range.first).isBlank()
                val misspelled = m.value.length in 2..24 && m.value.drop(if (initial) 1 else 0).none(Char::isUpperCase) && known?.invoke(m.value) == false
                val grammatical = m.value.lowercase() in shortFunctions || m.value.lowercase() in contractionBases
                if (m.value.length !in (if (grammatical) 1 else if (misspelled) 2 else 3)..24) continue
                val following = found.drop(i + 1).take(3).takeWhile {
                    !guarded(it) && (complete(it) || (it == found.last() &&
                        it.value.length >= (if (misspelled) 2 else 4) && known?.invoke(it.value) == true))
                }
                if (misspelled && following.firstOrNull()?.value?.let { it.length >= 2 && known?.invoke(it) == true } != true) continue
                val contraction = grammaticalAlternatives(m.value).any { '\'' in it }
                if (following.size < if (misspelled || contraction) 1 else 2) continue
                result += Target(before, m.range.first, m.range.last + 1, following.map { it.value }, initial, following.map { it.range.first })
            }
        }
        return result.takeLast(24)
    }

    /** Spelling closeness bounds the edit; meaning is decided separately by both sides of context. */
    fun distance(a: String, b: String): Int {
        val x = a.lowercase().replace('’', '\''); val y = b.lowercase().replace('’', '\'')
        val d = Array(x.length + 1) { IntArray(y.length + 1) }
        for (i in 0..x.length) d[i][0] = i
        for (j in 0..y.length) d[0][j] = j
        for (i in 1..x.length) for (j in 1..y.length) {
            d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + if (x[i - 1] == y[j - 1]) 0 else 1)
            if (i > 1 && j > 1 && x[i - 1] == y[j - 2] && x[i - 2] == y[j - 1]) d[i][j] = minOf(d[i][j], d[i - 2][j - 2] + 1)
        }
        return d[x.length][y.length]
    }

    fun choose(t: Target, candidates: List<String>, model: WordLm, active: () -> Boolean): Proposal? {
        if (!active()) return null
        val alternatives = candidates.filter { token.matches(it) && it.length <= 24 &&
            !it.equals(t.word, true) && candidateFits(t.word, it) }
            .distinctBy { it.lowercase() }.take(12).map { WordSuggester.caseLike(t.word, it) }
        if (alternatives.isEmpty()) return null
        val pool = listOf(t.word) + alternatives
        // There is no within-sentence prefix at the first word. BOS frequency must not
        // outweigh the grammatical evidence after it (What/What's, Ill/Will).
        val prior = (if (t.sentenceInitial) FloatArray(pool.size) else model.score(t.left, pool))
            ?.takeIf { it.size == pool.size && it.all(Float::isFinite) } ?: return null
        if (!active()) return null
        // Let the following word participate before pruning. At sentence starts the prefix
        // alone cannot distinguish a verb, a noun, or a contraction in this sentence.
        val firstRight = FloatArray(pool.size)
        for (i in pool.indices) {
            if (!active()) return null
            firstRight[i] = model.score(t.context(pool[i], 0), listOf(t.right.first()))?.singleOrNull()
                ?.takeIf { it.isFinite() } ?: return null
        }
        val ids = listOf(0) + alternatives.indices.map { it + 1 }.sortedByDescending { prior[it] + firstRight[it] }.take(3)
        val rightScores = HashMap<Int, List<Float>>()
        for (i in ids) {
            val scores = arrayListOf(firstRight[i])
            for (n in 1 until t.right.size) {
                if (!active()) return null
                val score = model.score(t.context(pool[i], n), listOf(t.right[n]))?.singleOrNull()?.takeIf { it.isFinite() } ?: return null
                scores += score
            }
            rightScores[i] = scores
        }
        if (!active()) return null
        fun total(i: Int) = prior[i] + rightScores.getValue(i).sum()
        val ranked = ids.sortedByDescending(::total)
        val best = ranked.first()
        if (best == 0) return null
        val original = rightScores.getValue(0)
        val improved = rightScores.getValue(best)
        val name = t.name || (!t.sentenceInitial && pool[best] != "I" && pool[best].any { it.isUpperCase() })
        val functionChange = t.word.lowercase() in shortFunctions && pool[best].lowercase() in shortFunctions && distance(t.word, pool[best]) == 2
        val margin = if (name) 6f else if (functionChange) 7f else 4.5f
        val rightGain = improved.sum() - original.sum()
        val priorGain = prior[best] - prior[0]
        // A common valid word can have a better frequency prior while making the following
        // clause much less likely. Permit only a one-edit lowercase substitution when that
        // right-context evidence is decisive on its own and the full sentence still agrees.
        // Keep names and weak evidence on the stricter path.
        val rightRanked = ids.sortedByDescending { rightScores.getValue(it).sum() }
        val contextual = !name && distance(t.word, pool[best]) == 1 &&
            rightRanked.first() == best && rightGain >= 4.5f && priorGain >= -2f &&
            total(best) - total(0) >= 3.5f &&
            improved.sum() - rightScores.getValue(rightRanked[1]).sum() >= 2.5f
        // Score the following phrase jointly: individual conditional probabilities can fall
        // as a grammatical construction changes even when the clause becomes much likelier.
        // Strong left context may decide a near-neutral clause, not a contradictory one.
        val supported = rightGain >= 2f ||
            ((priorGain >= if (name) 9f else 7f) && rightGain >= if (name) 0f else -0.5f)
        // A following noun can favor a generic location phrase ("by the keyboard") over
        // the grammatical link ("test of"). Require a decisive prefix winner and a joint
        // win, rather than demanding the same large runner-up margin from both signals.
        val decisiveFunction = !name && functionChange && priorGain >= 7f && rightGain >= -0.5f &&
            ids.all { prior[best] >= prior[it] } && prior[best] - prior[ranked[1]] >= 2.5f
        val runnerMargin = if (decisiveFunction) 0.5f else 2.5f
        if ((!contextual && (total(best) - total(0) < margin || total(best) - total(ranked[1]) < runnerMargin || !supported)) ||
            (name && improved.indices.any { improved[it] < original[it] - 1f })) return null
        val replacement = WordSuggester.caseLike(t.word, pool[best])
        val cased = if (t.sentenceInitial) replacement.replaceFirstChar(Char::uppercaseChar) else replacement
        if (!SentenceIntent.preserves(t.before, t.before.replaceRange(t.start, t.end, cased))) return null
        return Proposal(t, cased)
    }
}
