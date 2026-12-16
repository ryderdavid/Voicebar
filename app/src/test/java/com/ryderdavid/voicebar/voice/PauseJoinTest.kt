package com.ryderdavid.voicebar.voice

import kotlin.test.Test
import kotlin.test.assertEquals

/** voicebar-495c.12: a pause isn't typed as an ellipsis; the words just go on. */
class PauseJoinTest {
    @Test fun theEllipsisAtAPauseGoesAndTheNextWordGoesOn() {
        assertEquals("Combine both the no project chat and the tab bar",
            PauseJoin.join(listOf("Combine both the...", "No project chat and the...", "Tab bar")))
        assertEquals("when I pause it encodes", PauseJoin.join(listOf("when I pause… It encodes")))
        assertEquals("so then we go", PauseJoin.join(listOf("so then ... we go")))
    }

    @Test fun aSentenceEndKeepsItsCapital() {
        assertEquals("That's done. Next one", PauseJoin.join(listOf("That's done.", "Next one")))
        assertEquals("Really? Yes", PauseJoin.join(listOf("Really?...", "Yes")))
    }

    @Test fun iAndNamesAndAbbreviationsKeepTheirCapitals() {
        val names = setOf("Sarah")
        assertEquals("I asked Sarah and I'm sure the API works",
            PauseJoin.join(listOf("I asked...", "Sarah and...", "I'm sure the...", "API works"), names::contains))
    }

    @Test fun aTrailingEllipsisAndEmptyStretchesGo() {
        assertEquals("and then", PauseJoin.join(listOf("...", " and then...", "", "…")))
    }
}
