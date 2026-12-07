package com.ryderdavid.voicebar.voice

import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Autocorrect on space ([WordSuggester.correct]) against the real word list and a phone's QWERTY. */
@RunWith(RobolectricTestRunner::class)
class AutocorrectTest {
    private val s: WordSuggester by lazy {
        val lines = File("src/main/assets/words_en.txt").readLines().filter { it.contains('\t') }
        WordSuggester(lines.map { it.substringBefore('\t') }, freqs = IntArray(lines.size) { lines[it].substringAfter('\t').trim().toInt() },
            spelling = File("src/main/assets/spelling_en.txt").readLines())
    }

    // a 430-wide keyboard: keys 38 wide with 5 between, 46 tall with 8 between
    private val rows = listOf("qwertyuiop" to 0f, "asdfghjkl" to 0.5f, "zxcvbnm" to 1.5f)
    private val grid = KeyGrid(FloatArray(52).also { c ->
        for ((r, row) in rows.withIndex()) for ((i, ch) in row.second.let { off -> row.first.withIndex().map { it.index + off to it.value } }) {
            c[2 * (ch - 'a')] = 6f + 19f + i * 43f; c[2 * (ch - 'a') + 1] = 23f + r * 54f
        }
    }, 38f, 46f)
    private fun center(ch: Char) = ch.lowercaseChar().let { c -> Tap(grid.centers[2 * (c - 'a')], grid.centers[2 * (c - 'a') + 1]) }

    private fun active(word: String, aims: Map<Int, Pair<Char, Float>> = emptyMap()): TapWindow.Active =
        TapWindow.Active(word, word.mapIndexed { i, c ->
            val base = center(c)
            val (toward, fraction) = aims[i] ?: (c to 0f)
            val target = center(toward)
            val point = grid.normalized(base.x + (target.x - base.x) * fraction, base.y + (target.y - base.y) * fraction)!!
            TapEvidence(grid, if (fraction > .50f) toward else c.lowercaseChar(), c.lowercaseChar(), point, null, fraction < .30f,
                TapEvidence.Kind.DIRECT, TapEvidence.Cadence.FAST)
        }, null)

    private fun joined(first: String, second: String, toward: Char, centerSpace: Boolean = false) =
        active(second, mapOf(0 to (toward to .46f))).copy(boundary = TapWindow.Boundary(first, active(first).letters,
            TapEvidence(grid, if (centerSpace) ' ' else 'b', ' ', Tap(0f, 0f), null, centerSpace,
                TapEvidence.Kind.DIRECT, TapEvidence.Cadence.FAST)))

    @Test fun theRankedWordsKeepTheLiteralAndOfferARelevantManualRepair() {
        val decoder = TapDecoder(s)
        val edge = decoder.decode(active("ine", mapOf(0 to ('o' to .46f))))
        assertTrue(edge.ranked.any { it.family == TapDecoder.Family.LITERAL && it.replacement == "ine" })
        assertTrue(edge.alternatives.take(2).any { it.replacement == "one" })
        assertNull(edge.automatic)
        val accepted = decoder.decode(active("teh"), existingAutomatic = TapDecoder.Edit("teh", "the"))
        assertEquals("the", accepted.automatic?.replacement)
        assertTrue(accepted.ranked.any { it.replacement == "teh" })

        val explicit = WordSuggester(listOf("one"), extra = { listOf("Maro") }, freqs = intArrayOf(195)).apply { keep("ine") }
        for (word in listOf("ine", "one", "Maro")) {
            val protected = TapDecoder(explicit).decode(active(word), existingAutomatic = TapDecoder.Edit(word, "one"))
            assertEquals(listOf(word), protected.ranked.map { it.replacement })
            assertNull(protected.automatic)
        }
    }

    /**
     * A real word's slip onto the key beside ("fir" for "for", i tapped toward o) is offered; only
     * the context puts it in, and only where the tap leaned that way.
     */
    @Test fun aRealWordSlipIsOfferedAndOnlyContextPutsItIn() {
        val decoder = TapDecoder(s)
        val leaning = active("fir", mapOf(1 to ('o' to .49f)))
        val alone = decoder.decode(leaning)
        assertTrue(alone.alternatives.any { it.replacement == "for" }, "${alone.alternatives}")
        assertNull(alone.automatic, "never on its own")
        assertEquals("fir", alone.strip().first().replacement, "the word typed stays first")

        val literal = TapDecoder.Edit("fir", "fir")
        val meant = TapDecoder.Edit("fir", "for")
        val others = alone.forModel().associate { it.edit to -9f }
        val context = others + mapOf(literal to -9f, meant to -2f)
        assertEquals("for", decoder.decode(leaning, context = context).automatic?.replacement, "\"waiting fir you\": the context wants it")
        assertNull(decoder.decode(leaning, context = others + mapOf(literal to -6f, meant to -5f)).automatic, "a mild preference isn't enough")
        val off = active("fir", mapOf(1 to ('o' to .38f)))
        assertTrue(decoder.decode(off).alternatives.any { it.replacement == "for" }, "off center toward o: offered")
        assertNull(decoder.decode(off, context = context).automatic, "but not put in where the tap didn't lean that way")

        assertTrue(decoder.decode(active("fir")).alternatives.none { it.replacement == "for" }, "centered taps: nothing")
        assertTrue(decoder.decode(active("in", mapOf(0 to ('o' to .49f)))).alternatives.none { it.replacement == "on" },
            "common words don't give way to each other")
        assertTrue(decoder.decode(active("loon", mapOf(3 to ('m' to .49f)))).alternatives.none { it.replacement == "look" },
            "k isn't beside n (n sits under j): loon for look is no neighbor slip")
    }

    /** voicebar-ehp.9: "Greek god" typed with a slip; the commoner fix ("for", "good") used to go in whatever the context said. */
    @Test fun theContextsClearFavoriteBeatsTheCommonerFixOfAMisspelling() {
        val decoder = TapDecoder(s)
        for ((typed, commoner) in listOf("fod" to "for", "goid" to "good")) {
            val existing = TapDecoder.Edit(typed, commoner)
            val local = decoder.decode(active(typed), existing)
            assertEquals(commoner, local.automatic?.replacement, "with no context: the commoner fix, as before")
            fun ctx(god: Float) = local.forModel().associate { it.edit to when (it.replacement) { "god" -> god; typed -> -12f; else -> -9f } }
            assertEquals("god", decoder.withContext(local, existing, ctx(-2f)).automatic?.replacement, "\"Greek $typed\": the context wants god")
            assertEquals(commoner, decoder.withContext(local, existing, ctx(-7f)).automatic?.replacement, "a mild preference isn't enough")
        }
        // a real word typed isn't changed by this
        val real = TapDecoder.Edit("god", "good")
        val typedRight = decoder.decode(active("god"), real)
        assertTrue(decoder.withContext(typedRight, real, typedRight.forModel().associate { it.edit to if (it.replacement == "good") -1f else -9f })
            .automatic?.replacement != "food")
    }

    /**
     * Two slips in a word that isn't one ("kigratr" for "migrate", on the Fold 8, 7 Dec 2026): the
     * decoder alone puts nothing in, so the wider search runs off the input thread, and its one
     * clear winner goes in whether the taps were on the keys' centers or leaned. A competing repair
     * ("right" against "tight") still leaves the choice to the strip.
     */
    @Test fun theWiderSearchsClearWinnerFixesTwoSlips() {
        val decoder = TapDecoder(s)
        val expanded = s.expandedCandidates("kigratr")
        for (aims in listOf(emptyMap(), mapOf(0 to ('m' to .45f), 6 to ('e' to .45f)))) {
            val typed = active("kigratr", aims)
            val alone = decoder.decode(typed)
            assertNull(alone.automatic, "the bounded search alone leaves it ($aims)")
            assertEquals("migrate", s.correct("kigratr", typed.letters.map { it.measured }, grid, expanded = expanded))
            val fix = TapDecoder.Edit("kigratr", "migrate")
            assertTrue(TapDecoder.widerMayFix(alone, fix), "$aims: ${alone.alternatives}")
            val widened = decoder.decode(typed, fix, wider = listOf("migrate"))
            assertEquals("migrate", widened.automatic?.replacement, "$aims: ${widened.ranked}")
            assertEquals("migrate", widened.strip().first().replacement)
        }

        // under six letters the wider fix is only offered; from six it goes in
        val short = WordSuggester(listOf("house", "garden"), freqs = intArrayOf(150, 120))
        val house = TapDecoder(short).decode(active("jpuse"), TapDecoder.Edit("jpuse", "house"), wider = listOf("house"))
        assertNull(house.automatic, "${house.ranked}")
        assertEquals(listOf("house"), house.alternatives.map { it.replacement })
        val garden = TapDecoder(short).decode(active("harsen"), TapDecoder.Edit("harsen", "garden"), wider = listOf("garden"))
        assertEquals("garden", garden.automatic?.replacement, "${garden.ranked}")

        val lexicon = WordSuggester(listOf("right", "tight"), freqs = intArrayOf(171, 104))
        val weak = active("roght", mapOf(0 to ('t' to .37f), 1 to ('i' to .65f)))
        val right = TapDecoder.Edit("roght", "right")
        val tight = TapDecoder.Edit("roght", "tight")
        val competing = TapDecoder(lexicon).decode(weak, right)
        assertFalse(TapDecoder.widerMayFix(competing, tight), "commonness alone never picks between two repairs")
        assertFalse(TapDecoder.widerMayFix(competing, right))
        assertNull(TapDecoder(lexicon).decode(weak, right, wider = listOf("right")).automatic)
        assertNull(TapDecoder(lexicon).decode(weak, tight, wider = listOf("tight")).automatic, "nor when the wider pick is the two-slip word")
    }

    @Test fun twoNeighborDecodingRespondsToIndependentContactEvidenceWithTheSameLanguageScores() {
        val lexicon = WordSuggester(listOf("right", "tight"), freqs = intArrayOf(171, 104))
        val decoder = TapDecoder(lexicon)
        val literal = TapDecoder.Edit("roght", "roght")
        val right = TapDecoder.Edit("roght", "right")
        val tight = TapDecoder.Edit("roght", "tight")
        val strong = active("roght", mapOf(0 to ('t' to .75f), 1 to ('i' to .65f)))
        val weak = active("roght", mapOf(0 to ('t' to .37f), 1 to ('i' to .65f)))
        val context = mapOf(literal to -8f, right to -4f, tight to -.6f)
        val supported = decoder.decode(strong, right, context)
        assertEquals(listOf("tight", "right"), supported.ranked.take(2).map { it.replacement })
        assertEquals("tight", supported.automatic?.replacement)
        val conflicting = decoder.decode(weak, right, context)
        assertEquals("right", conflicting.ranked.first().replacement)
        assertTrue(conflicting.alternatives.any { it.family == TapDecoder.Family.TWO_NEIGHBORS })
        assertNull(conflicting.automatic)

        val withoutContext = decoder.decode(strong, right)
        assertNull(withoutContext.automatic)
        val scores = withoutContext.ranked.associate { it.edit to it.score }
        val tie = mapOf(literal to -8f, right to -4f, tight to (-4f + scores.getValue(right) - scores.getValue(tight)))
        assertNull(decoder.decode(strong, right, tie).automatic)

        val exhausted = decoder.decode(strong, right, context, limit = 25)
        assertEquals(25, exhausted.examined)
        assertTrue(exhausted.capped)
        assertNull(exhausted.automatic)
        assertTrue(exhausted.ranked.any { it.edit == literal })
        assertTrue(supported.examined < TapDecoder.HYPOTHESIS_LIMIT)
    }

    @Test fun aCrowdedShortlistRetainsTheLeadingChoicesFromEachEditFamily() {
        val word = "roght"
        val extraCandidates = (0..word.length).flatMap { i ->
            ('a'..'z').map { word.substring(0, i) + it + word.substring(i) }
        }
        val lexicon = WordSuggester(extraCandidates + listOf("right", "tight"))
        val decision = TapDecoder(lexicon).decode(active(word, mapOf(0 to ('t' to .46f), 1 to ('i' to .46f))))
        assertTrue(decision.capped)
        assertEquals(WordSuggester.MAX_CANDIDATES, decision.ranked.size)
        assertEquals(setOf(TapDecoder.Family.LITERAL, TapDecoder.Family.MISSING, TapDecoder.Family.NEIGHBOR,
            TapDecoder.Family.TWO_NEIGHBORS), decision.ranked.map { it.family }.toSet())
        assertNull(decision.automatic)
    }

    @Test fun aSingleTappedBoundaryAndExtraLetterCanBeRepairedAcrossTheSpan() {
        val decoder = TapDecoder(s)
        val simpleJoin = joined("ig", "noring", 'n', centerSpace = true)
        val simpleRepair = TapDecoder.Edit("ig noring", "ignoring")
        assertEquals(simpleRepair, decoder.decode(simpleJoin, simpleRepair).automatic?.edit)
        for ((input, expected) in listOf(joined("ma", "kde", 'j') to "made", joined("ga", "hmes", 'g') to "games")) {
            val decision = decoder.decode(input)
            val target = TapDecoder.Edit("${input.boundary?.word} ${input.word}", expected)
            assertEquals(TapDecoder.Family.JOIN_PLUS_EDIT, decision.ranked.first { it.edit == target }.family)
            assertEquals(target, decision.automatic?.edit)
            assertTrue(decision.ranked.any { it.family == TapDecoder.Family.LITERAL })
        }
        val deliberate = decoder.decode(joined("Ma", "kde", 'j', centerSpace = true))
        assertTrue(deliberate.alternatives.any { it.edit == TapDecoder.Edit("Ma kde", "Made") })
        assertNull(deliberate.automatic)
        for (decision in listOf(decoder.decode(joined("a", "part", 'o')),
            decoder.decode(joined("ma", "kde", 'j'), protectedBoundary = true), decoder.decode(active("kde")))) {
            assertTrue(decision.ranked.none { ' ' in it.source })
        }
        val kept = WordSuggester(listOf("made"), freqs = intArrayOf(169)).apply { keep("ma") }
        assertTrue(TapDecoder(kept).decode(joined("ma", "kde", 'j')).ranked.none { ' ' in it.source })
    }

    @Test fun heldOutTapFixturesImproveRepairRecallWithoutChangingCleanAndProtectedWords() {
        data class Fixture(val typed: TapWindow.Active, val intended: String, val protectBoundary: Boolean = false)
        val fixtures = listOf(
            Fixture(active("hrllo", mapOf(1 to ('e' to .46f))), "hello"),
            Fixture(active("jwllo", mapOf(0 to ('h' to .58f), 1 to ('e' to .58f))), "hello"),
            Fixture(active("wprl", mapOf(1 to ('o' to .58f), 3 to ('k' to .58f))), "work"),
            Fixture(active("thod", mapOf(2 to ('i' to .58f), 3 to ('s' to .58f))), "this"),
            Fixture(joined("se", "brved", 'v'), "served"),
            Fixture(active("meeting"), "meeting"),
            Fixture(active("them"), "them"),
            Fixture(active("kubectl"), "kubectl"),
            Fixture(joined("a", "part", 'o', centerSpace = true), "a part"),
            Fixture(joined("se", "brved", 'v'), "se brved", protectBoundary = true),
        )
        val decoder = TapDecoder(s)
        data class Metrics(var recalled: Int = 0, var automatic: Int = 0, var correct: Int = 0, var falseClean: Int = 0,
            var abstained: Int = 0) {
            fun observe(literal: String, intended: String, shown: List<String>, fixed: String?) {
                if (literal != intended && intended in shown) recalled++
                if (fixed == null) {
                    if (literal != intended) abstained++
                    return
                }
                automatic++
                if (fixed == intended) correct++
                if (literal == intended && fixed != literal) falseClean++
            }
        }
        val baseline = Metrics()
        val candidate = Metrics()
        var rawErrors = 0
        for ((typed, intended, protected) in fixtures) {
            val before = typed.boundary?.word?.plus(' ').orEmpty()
            val literal = before + typed.word
            if (literal != intended) rawErrors++
            val local = if (protected) null else s.correct(typed.word, typed.letters.map { it.measured }, grid)
            val join = typed.boundary?.takeUnless { protected }?.let { s.joinSlip(it.word, typed.word) }
            val original = when {
                join != null && (local == null || !s.known(typed.boundary?.word.orEmpty())) -> TapDecoder.Edit(literal, join)
                local != null -> TapDecoder.Edit(typed.word, local)
                else -> null
            }
            fun expand(edit: TapDecoder.Edit) = literal.removeSuffix(edit.source) + edit.replacement
            val completions = s.suggest(typed.word).map { before + it }
            val old = if (original == null) completions else (listOf(expand(original), literal) + completions).distinct().take(3)
            baseline.observe(literal, intended, old, original?.let(::expand))

            val decision = decoder.decode(typed, original, protectedBoundary = protected)
            val shown = (decision.strip().map { expand(it.edit) } + completions).distinct().take(3)
            candidate.observe(literal, intended, shown, decision.automatic?.edit?.let(::expand))
        }
        println("tap-fixture calibration raw=$rawErrors/${fixtures.size} both paths; baseline=$baseline; candidate=$candidate; negatives=${fixtures.size - rawErrors}")
        assertTrue(candidate.recalled > baseline.recalled)
        assertEquals(0, candidate.falseClean)
        assertTrue(candidate.automatic > 0)
        assertEquals(candidate.automatic, candidate.correct)
    }

    @Test fun bundledLexiconBaselineForThePublicTapFixture() {
        val centers = FloatArray(52)
        for ((row, letters) in listOf("qwertyuiop", "asdfghjkl", "zxcvbnm").withIndex()) {
            for ((column, ch) in letters.withIndex()) {
                centers[2 * (ch - 'a')] = column + row * .5f
                centers[2 * (ch - 'a') + 1] = row.toFloat()
            }
        }
        val baselineGrid = KeyGrid(centers, 1f, 1f)
        fun taps(word: String) = word.map { Tap(centers[2 * (it - 'a')], centers[2 * (it - 'a') + 1]) }

        assertEquals(listOf("inevitable", "inequality", "inevitably"), s.suggest("ine"))
        assertNull(s.correct("ine", taps("ine"), baselineGrid))
        assertTrue(s.expandedCandidates("ine").isEmpty())
        val expanded = s.expandedCandidates("roght")
        // listed words in use count as targets too (since the usage list vouches for words again)
        assertEquals(43, expanded.size)
        assertTrue("tight" in expanded)
        assertEquals("right", s.correct("roght", taps("roght"), baselineGrid))
        assertEquals("right", s.correct("roght", taps("roght"), baselineGrid, expanded = expanded))
        assertTrue(s.known("ma"))
        assertEquals("ode", s.correct("kde", taps("kde"), baselineGrid))
        assertNull(s.joinSlip("ma", "kde"))
    }

    /** A word a stray space broke, with a slip on top, put back only when the piece before isn't an ordinary word. */
    @Test fun brokenWordsWithASlipAreJoined() {
        val lines = File("src/main/assets/words_en.txt").readLines().filter { it.contains('\t') }
        val s = WordSuggester(lines.map { it.substringBefore('\t') }, freqs = IntArray(lines.size) { lines[it].substringAfter('\t').trim().toInt() },
            spelling = File("src/main/assets/spelling_en.txt").readLines(),
            casing = File("src/main/assets/casing_en.txt").readLines().filter { it.isNotBlank() && !it.startsWith("#") })
        assertEquals("with", s.joinSlip("ai", "h", grid), "the space for t, a for the w beside it (ai: AI typed in lowercase)")
        assertNull(s.joinSlip("ai", "h"), "without the keys, plain joins only")
        assertNull(s.joinSlip("The", "ine", grid), "an ordinary word, then one on its way")
        assertNull(s.joinSlip("ai", "is", grid), "the piece after is a word")
        assertEquals("ignoring", s.joinSlip("ig", "noring", grid))
    }

    /** [typed] tapped dead center on each key, except where [aimed] differs: there, [toward] of the way from the typed key toward the aimed one. */
    private fun fix(typed: String, aimed: String = typed, toward: Float = 0.45f): String? {
        val taps = typed.mapIndexed { i, c ->
            val a = aimed.getOrNull(i)
            if (a == null || a == c || aimed.length != typed.length) center(c)
            else center(c).let { t -> center(a).let { u -> Tap(t.x + (u.x - t.x) * toward, t.y + (u.y - t.y) * toward) } }
        }
        return s.correct(typed, taps, grid)
    }

    @Test fun aLetterHitOnItsNeighborIsPutRight() {
        assertEquals("the", fix("thw", "the"))
        assertEquals("you", fix("yoi", "you"))
        assertEquals("hello", fix("hrllo", "hello"))
        assertEquals("work", fix("wprk", "work"))
        assertEquals("and", fix("ane", "and"), "frequency-list membership is separate from spelling validity")
        assertEquals("good", fix("giod", "good"))
    }

    @Test fun swappedExtraAndMissedLetters() {
        assertEquals("the", fix("teh"))
        assertEquals("because", fix("becuase"))
        assertEquals("because", fix("becaue"))
        assertNull(fix("thn"), "then or than: too close to call")
        assertEquals("would", fix("wouldd"))
    }

    @Test fun theCaseCarriesOver() {
        assertEquals("The", fix("Teh"))
    }

    @Test fun realWordsAndUnknownOnesAreLeftAlone() {
        for (w in listOf("the", "hello", "form", "from", "lol", "ok", "kubectl", "zxqv", "siona")) assertNull(fix(w), w)
    }

    @Test fun yourOwnWordsAreLeftAlone() {
        val own = WordSuggester(listOf("the"), freqs = intArrayOf(255))
        own.learn("thw"); own.learn("thw")
        assertEquals("the", own.correct("thw", "thw".map { center(it) }, grid), "passive repetition must not teach a typo as correct")
        val kept = WordSuggester(listOf("the"), freqs = intArrayOf(255))
        assertEquals("the", kept.correct("thw", "thw".map { center(it) }, grid))
        kept.keep("thw")
        assertNull(kept.correct("thw", "thw".map { center(it) }, grid), "put back once with ⌫: it's meant")
    }

    @Test fun aTapInTheMiddleOfAKeyIsTrustedUnlessTheWordsUnambiguous() {
        // Valid words wait for semantics; an unambiguous typo can be repaired even with centered taps.
        assertNull(fix("tine", "tine"))
        assertNull(fix("tine", "time"), "a real word requires sentence context")
        assertEquals("make", fix("makr", "makr"))
        assertEquals("make", fix("makr", "make"))
        // "wjat" is nothing else, wherever j was hit
        assertEquals("what", fix("wjat", "wjat"))
    }

    /** A word model that likes [liked] by [by] over everything else. */
    private fun likes(liked: String, by: Float = 4.6f): (List<String>) -> FloatArray? = { c -> FloatArray(c.size) { if (c[it] == liked) 0f else -by } }

    /** Like [fix], with a word model. */
    private fun fixWith(lm: ((List<String>) -> FloatArray?)?, typed: String, aimed: String = typed, toward: Float = 0.45f, realWordsToo: Boolean = true): String? {
        val taps = typed.mapIndexed { i, c ->
            val a = aimed.getOrNull(i)
            if (a == null || a == c || aimed.length != typed.length) center(c)
            else center(c).let { t -> center(a).let { u -> Tap(t.x + (u.x - t.x) * toward, t.y + (u.y - t.y) * toward) } }
        }
        return s.correct(typed, taps, grid, lm, realWordsToo)
    }

    @Test fun aRealWordWaitsForSentenceContextEvenWhenThePrefixModelPrefersAnother() {
        // "I'm not finding or": both taps out toward i and t, and the words before want "it"
        assertNull(fixWith(likes("it"), "or", "it"))
        // taps squarely on o and r: meant, whatever the model thinks
        assertNull(fixWith(likes("it"), "or", "or"))
        // no words before, or no model: a real word stays
        assertNull(fixWith(likes("it"), "or", "it", realWordsToo = false))
        assertNull(fixWith(null, "or", "it"))
        // a model that only mildly prefers it isn't enough
        assertNull(fixWith(likes("it", by = 1f), "or", "it"))
    }

    @Test fun aRealWordOnlyLosesToASlipOfTheSameLength() {
        // "yours" and "your" are both meant: which depends on what comes after
        assertNull(fixWith(likes("your", by = 20f), "yours"))
        assertNull(fixWith(likes("thank", by = 20f), "thanks"))
    }

    @Test fun theModelPicksAmongTheWordsASlipCouldBe() {
        // "thn": then or than, too close to call by the taps alone; the words before decide
        assertEquals("than", fixWith(likes("than"), "thn"))
        assertEquals("then", fixWith(likes("then"), "thn"))
        // a model that can't say: as without one
        assertEquals("the", fixWith({ null }, "thw", "the"))
        assertNull(fixWith({ null }, "thn"))
    }

    @Test fun aWordPutBackIsKeptThroughASaveEvenWithAModel() {
        val one = WordSuggester(listOf("it", "or"), freqs = intArrayOf(218, 198))
        val taps = "or".map { c -> center(c).let { t -> center(if (c == 'o') 'i' else 't').let { u -> Tap(t.x + (u.x - t.x) * 0.45f, t.y + (u.y - t.y) * 0.45f) } } }
        assertNull(one.correct("or", taps, grid, likes("it")))
        one.keep("or")
        val two = WordSuggester(listOf("it", "or"), freqs = intArrayOf(218, 198)).apply { load(one.save()) }
        assertNull(two.correct("or", taps, grid, likes("it")), "put back once with ⌫: it's meant")
    }

    @Test fun theTrailFollowsTheWordAsItsTypedAndEdited() {
        val trail = TapTrail()
        val (t1, t2, t3) = Triple(Tap(1f, 1f), Tap(2f, 2f), Tap(3f, 3f))
        trail.typed("", 't', t1); trail.typed("t", 'h', t2); trail.typed("th", 'w', t3)
        assertEquals(listOf(t1, t2, t3), trail.forWord("thw"))
        // ⌫ took the w, and e was typed
        trail.typed("th", 'e', t3)
        assertEquals(listOf(t1, t2, t3), trail.forWord("the"))
        // letters it never saw typed count as certain
        assertEquals(listOf(t1, t2, t3, null), trail.forWord("then"))
        // a new word starts afresh; one with no taps at all is nothing to go on
        assertNull(trail.forWord("swiped"))
        trail.typed("", 'a', t1)
        assertEquals(listOf(t1), trail.forWord("a"))
    }


    /** "in the prevailing 30 years": a plural is never made possessive by anything automatic. */
    @Test fun aPluralIsNeverMadePossessive() {
        assertTrue(WordSuggester.pluralMadePossessive("years", "year's"))
        assertTrue(WordSuggester.pluralMadePossessive("Years", "years'"))
        assertFalse(WordSuggester.pluralMadePossessive("its", "it's"), "a contraction, not a possessive")
        assertFalse(WordSuggester.pluralMadePossessive("lets", "let's"))
        assertFalse(WordSuggester.pluralMadePossessive("year", "year's"))
        assertFalse(WordSuggester.pluralMadePossessive("years", "yeast"))
        assertEquals("in the prevailing 30 years, they said",
            WordSuggester.keepPlurals("in the prevailing 30 years, they sed", "in the prevailing 30 year's, they said", s::known),
            "the plural put back, the other fix kept")
        assertEquals("today's news", WordSuggester.keepPlurals("todays news", "today's news") { it != "todays" }, "not a word: the apostrophe is the fix")
        for (left in listOf("in the prevailing 30 ", "for 2,000 ", "thirty ", "twenty-five ".replace("-", " "), "several ", "(12 "))
            assertTrue(WordSuggester.afterACount(left), left)
        for (left in listOf("in the ", "1 ", "the city ", "")) assertFalse(WordSuggester.afterACount(left), left)
        assertTrue(TapDecoder(s).decode(active("years")).alternatives.none { '\'' in it.replacement }, "tapped: never offered as a fix")
    }
}
