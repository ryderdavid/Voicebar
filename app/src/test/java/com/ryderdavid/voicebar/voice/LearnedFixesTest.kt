package com.ryderdavid.voicebar.voice

import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class LearnedFixesTest {
    @Test fun semanticRefusalIsBoundedPersistedAndSpecificToContext() {
        val f = LearnedFixes()
        f.refuseContext("Are you okay with that?", "play")
        val saved = f.save()
        assertTrue(!saved.contains("Are you"), "do not persist literal sentence text")
        val restored = LearnedFixes().apply { load(saved) }
        assertTrue(restored.refusedContext("Are you okay with that?", "play"))
        assertTrue(!restored.refusedContext("Can you okay the music?", "play"))
        assertTrue(!restored.refused("okay", "play"))
        repeat(256) { restored.refuseContext("context $it", "word") }
        assertTrue(!restored.refusedContext("Are you okay with that?", "play"))
    }
    @Test fun theSameReplacementTwiceIsOffered() {
        val f = LearnedFixes()
        f.made("wires", "the most likely ", 0)
        assertNull(f.finished("words", "the most likely ", 1_000))
        f.made("wires", "pick the ", 10_000)
        assertEquals(LearnedFixes.Offer("wires", "words"), f.finished("words", "pick the ", 11_000))
        f.accept(LearnedFixes.Offer("wires", "words"))
        assertEquals("words", f.instead("wires"))
        assertEquals("Words", f.instead("Wires"))
        assertNull(f.instead("words"))
    }

    @Test fun onlyAWordInTheSamePlaceCounts() {
        val f = LearnedFixes()
        f.made("wires", "the most likely ", 0)
        assertNull(f.finished("words", "something else ", 1_000)) // typed further on: not a replacement
        f.made("wires", "a ", 0)
        assertNull(f.finished("wires", "a ", 1_000)) // the same word: kept
        f.made("wires", "b ", 0)
        assertNull(f.finished("words", "b ", LearnedFixes.WINDOW_MS + 1)) // long after
    }

    @Test fun declinedIsNeverOfferedAgainAndItAllSaves() {
        val f = LearnedFixes()
        repeat(2) { f.made("teh", "x$it ", 0); f.finished("the", "x$it ", 1) }
        f.decline(LearnedFixes.Offer("teh", "the"))
        repeat(3) { f.made("teh", "y$it ", 0); assertNull(f.finished("the", "y$it ", 1)) }
        f.accept(LearnedFixes.Offer("wierd", "weird"))
        f.refuse("its", "it's")
        val g = LearnedFixes().apply { load(f.save()) }
        assertEquals("weird", g.instead("wierd"))
        assertTrue(g.refused("its", "it's"))
        g.made("teh", "z ", 0)
        assertNull(g.finished("the", "z ", 1))
    }

    @Test fun takenBackIsForgotten() {
        val f = LearnedFixes()
        f.made("wires", "a ", 0)
        f.forget("a ")
        assertNull(f.finished("words", "a ", 1))
    }
}
