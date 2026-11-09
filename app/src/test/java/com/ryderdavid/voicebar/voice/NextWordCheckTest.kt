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

    @Test fun mixUpsWaitForAWordBeforeThemInTheSentence() {
        assertFalse(NextWordCheck.Pending("its", "").open)
        assertFalse(NextWordCheck.Pending("its", "Done. ").open)
        assertTrue(NextWordCheck.Pending("its", "Done. I think ").open)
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
}
