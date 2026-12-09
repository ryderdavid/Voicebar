package com.ryderdavid.voicebar.voice

import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Space slips against the real word list: how likely a word ends, run-together words split, broken words joined. */
@RunWith(RobolectricTestRunner::class)
class SpaceSlipsTest {
    private val s: WordSuggester by lazy {
        val lines = File("src/main/assets/words_en.txt").readLines().filter { it.contains('\t') }
        WordSuggester(lines.map { it.substringBefore('\t') }, freqs = IntArray(lines.size) { lines[it].substringAfter('\t').trim().toInt() },
            spelling = File("src/main/assets/spelling_en.txt").readLines())
    }

    @Test fun aWordIsLikelyToEndAfterAFinishedWordAndNotMidWord() {
        val mid = assertNotNull(s.endOdds("ignor"))
        assertTrue(mid < 0.01f, "ignor: $mid")
        val done = assertNotNull(s.endOdds("the"))
        assertTrue(done > 0.5f, "the: $done")
        assertNull(s.endOdds("qzx"), "nothing starts so")
        assertNull(s.endOdds(""))
    }

    @Test fun runTogetherWordsAreSplit() {
        assertEquals("the typed", s.splitSlip("thebtyped"), "b for a space")
        assertEquals("the typed", s.splitSlip("thetyped"), "a missed space")
        assertEquals("want to", s.splitSlip("wantnto"))
        assertEquals("The cat", s.splitSlip("Thebcat"), "the case carries over")
        assertEquals("I want", s.splitSlip("ibwant"))
    }

    @Test fun severalSpaceSlipsInOneWordAreSplit() {
        assertEquals("I know is", s.splitSlip("inknownis"), "n for a space, twice")
        for (w in listOf("mnbvc", "ananas")) assertNull(s.splitSlip(w), w)
    }

    @Test fun bottomRowKeysAreSpaceSlips() {
        assertEquals("want to", s.splitSlip("wantvto"), "v for a space")
        assertEquals("the typed", s.splitSlip("themtyped"), "m for a space")
    }

    @Test fun numbersTappedForTheLettersUnderThemAreRead() {
        assertEquals("look", s.digitSlip("lo9k"))
        assertEquals("week", s.digitSlip("we3k"))
        assertEquals("Look", s.digitSlip("Lo9k"), "the case carries over")
        for (w in listOf("mp3", "h2o", "covid19", "4k", "b2b", "abc123", "x86")) assertNull(s.digitSlip(w), w)
        assertNull(s.digitSlip("plain"), "no digit")
    }

    @Test fun wordsAndSingleSlipsAreNotSplit() {
        for (w in listOf("into", "apart", "the", "ignoring")) assertNull(s.splitSlip(w), w)
        assertNull(s.splitSlip("teh"), "a slip, not a split")
        assertNull(s.splitSlip("Johnson"), "a capitalized run isn't split on a missed space")
    }

    @Test fun brokenWordsAreJoined() {
        assertEquals("ignoring", s.joinSlip("ig", "noring"))
        assertEquals("ignoring", s.joinSlip("ig", "oring"), "the space where n went")
        assertEquals("Ignoring", s.joinSlip("Ig", "noring"))
        assertNull(s.joinSlip("a", "part"), "two words stay two words")
        assertNull(s.joinSlip("qz", "xv"))
    }
}
