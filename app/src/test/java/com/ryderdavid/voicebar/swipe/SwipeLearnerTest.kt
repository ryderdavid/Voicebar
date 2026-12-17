package com.ryderdavid.voicebar.swipe

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SwipeLearnerTest {
    private val lex = SwipeDecoder.Lexicon(sequenceOf("rider" to 90, "will" to 200, "hello" to 150, "rare" to 9))
    private val l = SwipeLearner().apply { cap = 160 }
    private var now = 1_000_000L

    /** A swipe gave [swiped] after [left]; you took it back and typed [typed] in its place. */
    private fun retake(swiped: String, typed: String, left: String = "hello "): List<SwipeLearner.Change> {
        val out = l.swiped(swiped, left, now) + l.finished(typed, left, now + 5_000, lex::freqOf)
        out.forEach { c -> if (c.freq == null) lex.remove(c.word) else lex.put(c.word, c.freq!!) }
        now += 60_000
        return out
    }

    private fun kept(swiped: String, left: String = "hello ") {
        l.swiped(swiped, left, now).applyTo()
        now += 10_000
        l.finished("next", "$left$swiped ", now, lex::freqOf).applyTo()   // the next word, somewhere else
        now += 60_000
    }

    private fun List<SwipeLearner.Change>.applyTo() = forEach { c -> if (c.freq == null) lex.remove(c.word) else lex.put(c.word, c.freq!!) }

    @Test fun aNameTypedOverASwipesWordIsLearnedBelowThatWord() {
        assertNull(lex.freqOf("Ryder"))
        assertEquals(listOf(SwipeLearner.Change("Ryder", 60)), retake("rider", "Ryder"))
        assertEquals(60, lex.freqOf("Ryder"))
        assertEquals(90, lex.freqOf("rider"), "the word it replaced stays as it was")
    }

    @Test fun itStartsBelowARareWord() {
        retake("rare", "Rafe")
        assertEquals(8, lex.freqOf("Rafe"))
    }

    @Test fun keptItClimbsAStepEachTimeUpToADictionaryWord() {
        retake("rider", "Ryder")
        kept("Ryder"); assertEquals(85, lex.freqOf("Ryder"))
        kept("Ryder"); assertEquals(110, lex.freqOf("Ryder"))
        repeat(10) { kept("Ryder") }
        assertEquals(160, lex.freqOf("Ryder"))
    }

    @Test fun changedBackItDropsAStepAndAtNoneItsForgotten() {
        retake("rider", "Ryder")
        kept("Ryder")
        retake("Ryder", "rider")
        assertEquals(60, lex.freqOf("Ryder"))
        assertEquals(90, lex.freqOf("rider"))
        retake("Ryder", "rider")
        assertNull(lex.freqOf("Ryder"))
        assertTrue(l.words().isEmpty())
    }

    @Test fun onlyARealRetakeTeaches() {
        // somewhere else
        assertTrue((l.swiped("rider", "hello ", now) + l.finished("Ryder", "goodbye ", now + 5_000, lex::freqOf)).isEmpty())
        // too late
        assertTrue((l.swiped("rider", "hello ", now) + l.finished("Ryder", "hello ", now + SwipeLearner.WINDOW_MS + 1, lex::freqOf)).isEmpty())
        // not what that swipe could have been: another first letter, another last key, far longer
        assertTrue(retake("rider", "Bobby").isEmpty())
        assertTrue(retake("rider", "rival").isEmpty())
        assertTrue(retake("rider", "Rodriguez").isEmpty())
        // a word swiping already has (it's no help to learn it): nothing changes
        assertTrue(retake("rider", "rare").isEmpty())
        assertEquals(9, lex.freqOf("rare"))
        // not letters a swipe can spell
        assertTrue(retake("rider", "Rénéer").isEmpty())
    }

    @Test fun aWordWithAnotherWordsLettersIsNeverTouched() {
        lex.put("Will", 60)
        assertEquals(200, lex.freqOf("will"))
        lex.remove("Will")
        assertEquals(200, lex.freqOf("will"))
    }

    @Test fun unusedWordsFade() {
        retake("rider", "Ryder")
        kept("Ryder")
        assertEquals(listOf(SwipeLearner.Change("Ryder", 60)), l.fade(now + SwipeLearner.FADE_MS))
        assertEquals(listOf(SwipeLearner.Change("Ryder", null)), l.fade(now + 2 * SwipeLearner.FADE_MS))
    }

    @Test fun itSurvivesASave() {
        retake("rider", "Ryder")
        kept("Ryder")
        val back = SwipeLearner().apply { cap = 160; load(l.save()) }
        assertEquals(listOf(SwipeLearner.Change("Ryder", 85)), back.words())
    }

    @Test fun removedByHand() {
        retake("rider", "Ryder")
        val rev = l.revision
        l.remove("ryder")
        assertTrue(l.words().isEmpty())
        assertTrue(l.revision > rev)
    }

    @Test fun fits() {
        assertTrue(SwipeLearner.fits("Ryder", "rider"))
        assertFalse(SwipeLearner.fits("Siobhan", "sophia"))
        assertTrue(SwipeLearner.fits("Kai", "kao"))          // i and o beside
        assertTrue(SwipeLearner.fits("Raj", "rah"))          // j and h beside
        assertFalse(SwipeLearner.fits("Raj", "rap"))
    }
}
