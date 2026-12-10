package com.ryderdavid.voicebar.voice

import com.ryderdavid.voicebar.tuning.T

/** Lexical choices for one measured word and its preceding tapped boundary. */
internal class TapDecoder(private val dictionary: WordSuggester) {
    enum class Family { LITERAL, NEIGHBOR, EXTRA, SWAP, MISSING, TWO_NEIGHBORS, WIDER, SPLIT, JOIN, JOIN_PLUS_EDIT }
    data class Edit(val source: String, val replacement: String)
    data class Choice(val source: String, val replacement: String, val family: Family, val score: Float, val supported: Boolean = false) {
        val edit get() = Edit(source, replacement)
    }
    data class Decision(val ranked: List<Choice>, val automatic: Choice?, val examined: Int, val capped: Boolean) {
        val alternatives get() = ranked.filter { it.family != Family.LITERAL && it != automatic }

        fun strip(): List<Choice> = if (alternatives.isEmpty() && automatic == null) emptyList() else
            (listOfNotNull(automatic, ranked.firstOrNull { it.family == Family.LITERAL }) + alternatives).take(3)

        fun forModel(): List<Choice> = (listOfNotNull(ranked.firstOrNull { it.family == Family.LITERAL }, automatic) +
            ranked.distinctBy { it.family } + ranked).distinctBy { it.edit }.take(WordSuggester.LM_CANDIDATES)
    }

    fun decode(
        active: TapWindow.Active,
        existingAutomatic: Edit? = null,
        context: Map<Edit, Float> = emptyMap(),
        limit: Int = HYPOTHESIS_LIMIT,
        protectedBoundary: Boolean = false,
        wider: List<String> = emptyList(),
    ): Decision {
        val word = active.word
        val lower = word.lowercase()
        val layout = active.letters.firstOrNull()?.layout
        if (word.length !in 1..WordSuggester.MAX_TOKEN || lower.any { it !in 'a'..'z' } ||
            layout == null || active.letters.size != word.length || dictionary.explicitlyKept(word)) {
            return Decision(listOf(Choice(word, word, Family.LITERAL, 0f)), null, 0, false)
        }
        val knownWord = dictionary.known(word)
        if (active.boundary?.let { dictionary.explicitlyKept("${it.word} $word") } == true) {
            return Decision(listOf(Choice(word, word, Family.LITERAL, 0f)), null, 0, false)
        }
        val boundary = active.boundary?.takeIf { !protectedBoundary && it.word.all { c -> c.lowercaseChar() in 'a'..'z' } &&
            it.word.length + 1 + word.length <= WordSuggester.MAX_TOKEN && !dictionary.explicitlyKept(it.word) &&
            !(knownWord && dictionary.known(it.word)) }
        val keptFirst = boundary?.let { dictionary.repairLexeme(it.word.lowercase()) }?.let { WordSuggester.lnWeight(it.frequency) * T.autocorrectKeptFirstBonus.v } ?: 0f
        val keptWord = if (knownWord) dictionary.repairLexeme(lower)?.let { WordSuggester.lnWeight(it.frequency) * T.autocorrectKeptWordBonus.v } ?: 0f else 0f
        val literal = Choice(word, word, Family.LITERAL, keptFirst + keptWord)

        val choices = HashMap<Edit, Choice>()
        var examined = 0
        fun visit() = if (examined >= limit) false else {
            examined++
            true
        }
        fun add(choice: Choice) {
            if (choice.score > (choices[choice.edit]?.score ?: Float.NEGATIVE_INFINITY)) choices[choice.edit] = choice
        }
        fun offer(candidate: String, family: Family, cost: Float, supported: Boolean = false, source: String = word, caseFrom: String = source) {
            val lexeme = dictionary.repairLexeme(candidate) ?: return
            val replacement = WordSuggester.caseLike(caseFrom, lexeme.word)
            val score = WordSuggester.FREQ_WEIGHT * WordSuggester.lnWeight(lexeme.frequency) - cost + if (source == word) keptFirst else 0f
            add(Choice(source, replacement, family, score, supported))
        }
        var complete = knownWord || word.length == 1 || dictionary.visitSingleEdits(lower, layout) { candidate, edit, at ->
            if (!visit()) return@visitSingleEdits false
            val contact = active.letters[at.coerceAtMost(lower.lastIndex)]
            val gain = if (edit == WordSuggester.LetterEdit.NEIGHBOR) contact.fit(candidate[at]) - contact.fit(lower[at]) else 0f
            val cost = when (edit) {
                WordSuggester.LetterEdit.NEIGHBOR -> neighborCost(gain)
                WordSuggester.LetterEdit.EXTRA -> WordSuggester.EXTRA_COST
                WordSuggester.LetterEdit.SWAP -> WordSuggester.SWAP_COST
                WordSuggester.LetterEdit.MISSING -> WordSuggester.MISSED_COST
            }
            val family = when (edit) {
                WordSuggester.LetterEdit.NEIGHBOR -> Family.NEIGHBOR
                WordSuggester.LetterEdit.EXTRA -> Family.EXTRA
                WordSuggester.LetterEdit.SWAP -> Family.SWAP
                WordSuggester.LetterEdit.MISSING -> Family.MISSING
            }
            offer(candidate, family, cost, family == Family.NEIGHBOR && supports(contact, gain))
            true
        }
        // A real word ("loon") is only weighed against a key beside one of its letters where the tap
        // landed off center toward it, giving a far commoner word ("look"). It never goes in on its
        // own: it's offered in the strip, and only the word model's context, weighed in [rank], can
        // put it in, and then only where the tap leaned that way.
        if (complete && knownWord && word.length >= 2) {
            val typed = dictionary.repairLexeme(lower, 0)?.frequency ?: 0
            letters@ for (i in lower.indices) {
                val contact = active.letters[i]
                if (contact.center) continue
                val base = contact.fit(lower[i])
                for (other in 'a'..'z') {
                    if (!layout.neighbors(lower[i], other)) continue
                    val gain = contact.fit(other) - base
                    if (gain < MIN_PLAUSIBLE_GAIN) continue
                    if (!visit()) { complete = false; break@letters }
                    val candidate = lower.substring(0, i) + other + lower.substring(i + 1)
                    val lexeme = dictionary.repairLexeme(candidate) ?: continue
                    if (lexeme.frequency < typed + REAL_WORD_GAP) continue
                    offer(candidate, Family.NEIGHBOR, neighborCost(gain) + REAL_WORD_COST, supports(contact, gain))
                }
            }
        }
        val positions = if (complete && !knownWord) uncertainPositions(lower, active.letters, layout) else emptyList()
        if (positions.size == 2) {
            val first = positions[0]
            val second = positions[1]
            combinations@ for (a in first.letters) for (b in second.letters) {
                if (!visit()) { complete = false; break@combinations }
                val candidate = lower.toCharArray().apply { this[first.at] = a.letter; this[second.at] = b.letter }.concatToString()
                offer(candidate, Family.TWO_NEIGHBORS, neighborCost(a.gain) + neighborCost(b.gain) + TWO_EDIT_COST,
                    supports(active.letters[first.at], a.gain) && supports(active.letters[second.at], b.gain))
            }
        }
        // the wider search's pick ([WordSuggester.correct] with its expanded words, run off the input
        // thread): two slips anywhere in the word, "kigratr" for "migrate", though no tap leaned
        if (complete && !knownWord && wider.isNotEmpty()) {
            val taps = active.letters.map { it.measured }
            for (candidate in wider) {
                if (!visit()) { complete = false; break }
                val cost = dictionary.slipCost(lower, candidate, taps, layout) ?: continue
                offer(candidate, Family.WIDER, cost)
            }
        }
        if (complete && !knownWord) dictionary.splitSlip(word)?.let { split ->
            if (visit()) add(Choice(word, split, Family.SPLIT, keptFirst + T.autocorrectSplitScore.v)) else complete = false
        }
        if (complete && boundary != null) {
            complete = visitBoundaryEdits(active, boundary, layout, ::visit) { candidate, source, family, cost, supported ->
                // in the capitals it was typed in: "ai h" for "with", though "ai" was put as "AI"
                offer(candidate, family, cost, supported, source, caseFrom = "${boundary.typed} $word")
            }
        }
        val local = retain(choices.values + literal)
        val capped = !complete || choices.size + 1 > local.size
        return rank(local, existingAutomatic, examined, capped, context)
    }

    fun withContext(local: Decision, existingAutomatic: Edit?, context: Map<Edit, Float>): Decision =
        rank(local.ranked, existingAutomatic, local.examined, local.capped, context)

    private fun rank(local: List<Choice>, existingAutomatic: Edit?, examined: Int, capped: Boolean, context: Map<Edit, Float>): Decision {
        val literal = local.first { it.family == Family.LITERAL }
        val literalContext = context[literal.edit]?.takeIf(Float::isFinite)
        val ranked = local.map { choice ->
            val score = context[choice.edit]?.takeIf(Float::isFinite)
            if (literalContext == null || score == null) choice
            else choice.copy(score = choice.score + (score - literalContext).let { d -> val c = T.autocorrectContextSwing.v; d.coerceIn(-c, c) })
        }.sortedWith(ORDER)
        val best = ranked.first()
        val runner = ranked.getOrNull(1)
        // a real word gives way only where the context alone wants the other one, by [WordSuggester.WORD_LM_MARGIN]
        // (its being commoner doesn't count): "fir" to "for" in "waiting fir you", not in "a fir tree"
        val realWord = ' ' !in literal.source && dictionary.known(literal.source)
        fun contextWants(c: Choice) = c.source != literal.source || !realWord ||
            (context[c.edit] ?: Float.NEGATIVE_INFINITY) - (literalContext ?: Float.POSITIVE_INFINITY) >= WordSuggester.WORD_LM_MARGIN
        val previous = ranked.firstOrNull { it.edit == existingAutomatic && it.family != Family.LITERAL }
        // a two-slip word competes with the automatic fix, unless it is that fix (the wider search,
        // [WordSuggester.correct] with its expanded words, found it clear of every other); and a
        // two-slip fix competes with any other repair, since commonness alone settles neither
        val widePrevious = previous?.family in WIDE_FAMILIES
        val ambiguous = ranked.any { (it.family in WIDE_FAMILIES && it.edit != existingAutomatic) ||
            (widePrevious && it.family != Family.LITERAL && it.edit != existingAutomatic) ||
            (it.family == Family.JOIN_PLUS_EDIT && it.score >= best.score - RUNNER_MARGIN) }
        // a word that isn't one is changed anyway: where the context clearly wants another of its
        // fixes over the commoner one, that one ("Greek fod" and "Greek goid" give "god", not
        // "for" or "good"), though no tap leaned its way (a missed or extra letter never does)
        val contextOverrules = previous != null && !realWord && best !== previous && best.family != Family.LITERAL &&
            best.source == literal.source && literalContext != null && runner != null &&
            (context[best.edit] ?: Float.NEGATIVE_INFINITY) - (context[previous.edit] ?: Float.POSITIVE_INFINITY) >= WordSuggester.WORD_LM_MARGIN &&
            best.score - literal.score >= ORIGINAL_MARGIN && best.score - runner.score >= RUNNER_MARGIN
        val automatic = when {
            capped -> null
            best.family != Family.LITERAL && best.supported && literalContext != null &&
                context[best.edit]?.isFinite() == true && runner != null && context[runner.edit]?.isFinite() == true &&
                best.score - literal.score >= ORIGINAL_MARGIN && best.score - runner.score >= RUNNER_MARGIN && contextWants(best) -> best
            best.family == Family.JOIN_PLUS_EDIT && best.supported && literalContext == null && runner != null &&
                best.score - literal.score >= COMPOUND_MARGIN && best.score - runner.score >= RUNNER_MARGIN -> best
            ambiguous -> null
            contextOverrules -> best
            // a two-slip fix of a short word is only offered: two slips in four or five letters
            // land near several words ("bset": best, beat, beet, bust)
            widePrevious && literal.source.length < WIDER_AUTOMATIC_MIN_LENGTH -> null
            // Preserve the existing high-confidence split/join scorer. Its two-known-word and
            // explicit-word guards have already run before this decision reaches the decoder.
            else -> previous
        }
        return Decision(ranked, automatic, examined, capped)
    }

    private fun visitBoundaryEdits(
        active: TapWindow.Active,
        boundary: TapWindow.Boundary,
        layout: KeyGrid,
        visit: () -> Boolean,
        offer: (String, String, Family, Float, Boolean) -> Unit,
    ): Boolean {
        val source = "${boundary.word} ${active.word}"
        val joined = (boundary.word + active.word).lowercase()
        val letters = boundary.letters + active.letters
        val edge = !boundary.space.center
        val spaceCost = if (edge) T.spaceEdgeCost.v else T.spaceCenterCost.v
        dictionary.joinSlipCost(boundary.typed, active.word, layout)?.let { (joinedWord, slips) ->
            if (!visit()) return false
            offer(joinedWord.lowercase(), source, Family.JOIN, spaceCost + slips, edge)
        }
        return dictionary.visitSingleEdits(joined, layout) { candidate, edit, at ->
            if (!visit()) return@visitSingleEdits false
            val contact = letters[at.coerceAtMost(letters.lastIndex)]
            val gain = if (edit == WordSuggester.LetterEdit.NEIGHBOR) contact.fit(candidate[at]) - contact.fit(joined[at]) else 0f
            val weakExtra = edit == WordSuggester.LetterEdit.EXTRA && !contact.center &&
                (contact.cadence == TapEvidence.Cadence.FAST || contact.cadence == TapEvidence.Cadence.MEDIUM) &&
                kotlin.math.abs(at - boundary.word.length) <= 1
            val cost = when (edit) {
                WordSuggester.LetterEdit.NEIGHBOR -> neighborCost(gain) + T.spaceJoinNeighborExtra.v
                WordSuggester.LetterEdit.EXTRA -> if (weakExtra) T.spaceJoinWeakExtra.v else WordSuggester.EXTRA_COST
                WordSuggester.LetterEdit.SWAP -> WordSuggester.SWAP_COST + T.spaceJoinSwapExtra.v
                WordSuggester.LetterEdit.MISSING -> WordSuggester.MISSED_COST
            }
            val supported = edge && (weakExtra || edit == WordSuggester.LetterEdit.NEIGHBOR && supports(contact, gain))
            offer(candidate, source, Family.JOIN_PLUS_EDIT, spaceCost + cost, supported)
            true
        }
    }

    private data class Neighbor(val letter: Char, val gain: Float)
    private data class Position(val at: Int, val letters: List<Neighbor>)

    private fun uncertainPositions(word: String, contacts: List<TapEvidence>, layout: KeyGrid): List<Position> =
        word.indices.mapNotNull { i ->
            val contact = contacts[i]
            if (contact.center) return@mapNotNull null
            val base = contact.fit(word[i])
            val nearby = ('a'..'z').asSequence().filter { layout.neighbors(word[i], it) }
                .map { Neighbor(it, contact.fit(it) - base) }.filter { it.gain >= MIN_PLAUSIBLE_GAIN }
                .sortedByDescending { it.gain }.take(2).toList()
            if (nearby.isEmpty()) null else Position(i, nearby)
        }.sortedByDescending { it.letters.first().gain }.take(2)

    private fun retain(choices: Collection<Choice>): List<Choice> {
        val ranked = choices.sortedWith(ORDER)
        val familyBest = ranked.distinctBy { it.family }
        return (familyBest + ranked).distinctBy { it.edit }.take(WordSuggester.MAX_CANDIDATES)
    }

    private fun supports(contact: TapEvidence, gain: Float) = !contact.center && gain >= MIN_SUPPORTED_GAIN

    private fun neighborCost(gain: Float) = (1f - gain).coerceIn(T.tapNeighborCostFloor.v, 3f)

    companion object {
        const val HYPOTHESIS_LIMIT = 1_904
        /**
         * The shortest word a two-slip fix goes into by itself. In a simulation on the bundled
         * list (two key-beside slips, common words), the word meant was the only candidate for
         * 23% of 4-letter typos, 61% of 5, 82% of 6 and 90% of 7.
         */
        val WIDER_AUTOMATIC_MIN_LENGTH get() = T.autocorrectWiderAutoMinLength.v

        /**
         * Whether the wider search's [fixed] may become [local]'s automatic fix: only where the
         * decoder found none and offered no repair but that one. Commonness alone never settles
         * two repairs ("right" or "tight"), so a competing one leaves the choice to the strip.
         */
        fun widerMayFix(local: Decision, fixed: Edit): Boolean =
            local.automatic == null && !local.capped && local.alternatives.all { it.edit == fixed }
        private val MIN_PLAUSIBLE_GAIN get() = T.tapMinPlausibleGain.v
        private val MIN_SUPPORTED_GAIN get() = T.tapMinSupportedGain.v
        private val TWO_EDIT_COST get() = T.autocorrectTwoEditCost.v
        private val ORIGINAL_MARGIN get() = T.autocorrectOriginalMargin.v
        private val COMPOUND_MARGIN get() = T.autocorrectCompoundMargin.v
        private val RUNNER_MARGIN get() = T.autocorrectRunnerMargin.v
        /** A real word gives way only to one at least this much commoner (46 is ten times). */
        private val REAL_WORD_GAP get() = T.autocorrectRealWordGap.v
        /** And at this cost on top of the slip's, so the context has to want it. */
        private val REAL_WORD_COST get() = T.autocorrectRealWordCost.v
        private val ORDER = compareByDescending<Choice> { it.score }.thenBy { it.replacement }
        /** Repairs of two slips: each competes with any other automatic fix. */
        private val WIDE_FAMILIES = setOf(Family.TWO_NEIGHBORS, Family.WIDER)
    }
}
