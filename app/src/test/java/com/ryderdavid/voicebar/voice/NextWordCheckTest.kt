package com.ryderdavid.voicebar.voice

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NextWordCheckTest {
    @Test fun mixUpsComeInTheWordsCase() {
        assertEquals(listOf("it's"), NextWordCheck.confusables("its"))
        assertEquals(listOf("It's"), NextWordCheck.confusables("Its"))
        assertTrue("they're" in NextWordCheck.confusables("their"))
        assertTrue(NextWordCheck.confusables("table").isEmpty())
    }

    @Test fun aSwipeIsWeighedAmongItsOtherWords() {
        val p = NextWordCheck.Pending("wires", "the most likely ", listOf("wires" to -1.0, "words" to -1.5, "wired" to -3.0))
        assertTrue(p.open && p.bySwipe)
        assertEquals(listOf("wires", "words", "wired"), p.words)
        // a typed word in no set, with no swipe: nothing to weigh
        assertFalse(NextWordCheck.Pending("table", "the ").open)
        // a swiped word that's a mix-up is weighed among its mix-ups
        val q = NextWordCheck.Pending("its", "so ", listOf("its" to 0.0, "ita" to -2.0))
        assertFalse(q.bySwipe)
        assertEquals(listOf("its", "it's"), q.words)
    }

    @Test fun initialContractionsWaitForRightContextToo() {
        assertTrue(NextWordCheck.Pending("Its", "").open)
        assertTrue(NextWordCheck.Pending("Its", "Done. ").open)
        assertTrue(NextWordCheck.Pending("Were", "Hi\n").open)
        assertEquals(listOf("Were", "We're"), NextWordCheck.Pending("Were", "").words)
        assertFalse(NextWordCheck.Pending("Where", "").open)
        assertFalse(NextWordCheck.Pending("To", "").open)
        assertTrue(NextWordCheck.Pending("its", "Done. I think ").open)
    }

    @Test fun initialContractionsNeedAgreementAndNeverAskForAnEmptyPrefix() {
        for (left in listOf("", "Done. ", "Hi\n")) {
            val p = NextWordCheck.Pending("Were", left)
            fun scores(before: String, words: List<String>): FloatArray {
                assertEquals(listOf("on"), words)
                return floatArrayOf(if (before == left + "We're ") -1f else -6f)
            }
            assertEquals("We're", NextWordCheck.choose(p, "on", ::scores, ::scores))
            assertNull(NextWordCheck.choose(p, "on", ::scores, { _, _ -> null }))
            assertNull(NextWordCheck.choose(p, "on", ::scores, { _, _ -> floatArrayOf(-3f) }))
            assertEquals("$left" + "Were on", p.expected("on"))
        }
    }

    @Test fun midSentenceAndSwipeScoringKeepTheirPriors() {
        val p = NextWordCheck.Pending("its", "I think ")
        val score = { before: String, _: List<String> -> when (before) {
            "I think " -> floatArrayOf(-3f, -4f)
            "I think its " -> floatArrayOf(-5f)
            "I think it's " -> floatArrayOf(-1f)
            else -> error(before)
        } }
        assertEquals("it's", NextWordCheck.choose(p, "a", score, { _, _ -> error("No initial guard mid-sentence") }))
        val swipe = NextWordCheck.Pending("wires", "", listOf("wires" to -1.0, "words" to -1.5))
        assertEquals("words", NextWordCheck.choose(swipe, "are", { before, _ ->
            floatArrayOf(if (before == "words ") -1f else -5f)
        }))
    }

    @Test fun calibratedModelsCorrectInitialContractionsWithoutBreakingValidOpenings() {
        // Real ExecuTorch model output, not scores tailored to the decision function. Includes
        // valid Were all/the/you/they, Your phone/turn, Its own, and lexical lookalikes to leave alone.
        data class Row(val model: String, val word: String, val next: String, val want: String, val scores: Map<String, Float>)
        val rows = javaClass.getResourceAsStream("/next_word_initial_scores.tsv")!!.bufferedReader().useLines { lines ->
            lines.filter { it.isNotBlank() && !it.startsWith("#") }.map { line ->
                val c = line.split('\t')
                Row(c[0], c[1], c[2], c[3], c[4].split('|').zip(c[5].split('|').map { it.toFloat() }).toMap())
            }.toList()
        }
        val lookup = rows.associateBy { Triple(it.model, it.word, it.next) }
        fun score(r: Row): (String, List<String>) -> FloatArray? = { before, words ->
            assertEquals(listOf(r.next), words)
            floatArrayOf(r.scores.getValue(before.removeSuffix(" ")))
        }
        for (r in rows.filter { it.model == "smol" }) {
            val p = NextWordCheck.Pending(r.word, "")
            if (!p.open) { assertEquals(r.word, r.want); continue }
            val f = lookup.getValue(Triple("futo", r.word, r.next))
            assertEquals(r.want, NextWordCheck.choose(p, r.next, score(r), score(f)) ?: r.word, "${r.word} ${r.next}")
            // The fallback is allowed to abstain; it must preserve every correct opening too.
            if (r.want == r.word) assertNull(NextWordCheck.choose(p, r.next, score(f)), "FUTO: ${r.word} ${r.next}")
        }
        assertTrue(rows.size > 300)
    }

    @Test fun theWordAfterHasToClearlyFavorAnother() {
        val w = listOf(NextWordCheck.Weighed("wires", -1.0, -6.0), NextWordCheck.Weighed("words", -1.5, -2.0))
        assertEquals("words", NextWordCheck.decide("wires", w, NextWordCheck.SWIPE_MARGIN))
        val close = listOf(NextWordCheck.Weighed("its", -2.0, -3.0), NextWordCheck.Weighed("it's", -2.5, -1.0))
        assertNull(NextWordCheck.decide("its", close, NextWordCheck.MIXUP_MARGIN)) // 1.5 better: not enough for a typed word
        val clear = listOf(NextWordCheck.Weighed("its", -2.0, -6.0), NextWordCheck.Weighed("it's", -2.5, -1.0))
        assertEquals("it's", NextWordCheck.decide("its", clear, NextWordCheck.MIXUP_MARGIN))
        assertNull(NextWordCheck.decide("its", listOf(NextWordCheck.Weighed("it's", 0.0, 0.0)), 1.0)) // not among them
    }

    @Test fun theFieldHasToStillReadTheSame() {
        val e = NextWordCheck.Pending("its", "I think ").expected("a")
        assertEquals("I think its a", e)
        assertEquals("", NextWordCheck.trailing("Well, I think its a", e))
        assertEquals(" ", NextWordCheck.trailing("I think its a ", e))
        assertEquals(". ", NextWordCheck.trailing("I think its a. ", e))
        assertNull(NextWordCheck.trailing("I think its a g", e))
        assertNull(NextWordCheck.trailing("I think its an", e))
    }

    @Test fun aLateInitialCheckPreservesContinuedTypingAndPunctuation() {
        val p = NextWordCheck.Pending("Were", "")
        val e = p.expected("on")
        for (tail in listOf(" ", " the", " the plane!", " the plane! Next sentence")) {
            val before = e + tail
            val trailing = NextWordCheck.trailing(before, e, followingWords = true)!!
            // The service replaces only the original word and commits the untouched suffix.
            val after = " on$trailing"
            assertEquals("We're on$tail", before.dropLast(p.word.length + after.length) + "We're" + after)
        }
        assertNull(NextWordCheck.trailing("Were only", e, followingWords = true))
        assertNull(NextWordCheck.trailing("Were off the plane", e, followingWords = true))
        assertNull(NextWordCheck.trailing("Was on the plane", e, followingWords = true))
    }
}
