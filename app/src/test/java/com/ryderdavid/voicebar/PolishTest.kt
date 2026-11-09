package com.ryderdavid.voicebar

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PolishTest {
    @Test fun aFewSlipsFixedIsUsed() {
        assertTrue(Polish.acceptable("its a nice day, i think their coming", "It's a nice day, I think they're coming"))
        assertTrue(Polish.acceptable("the most likely wires", "the most likely words"))
    }

    @Test fun aRewriteIsNot() {
        assertFalse(Polish.acceptable("can you send it", "Could you please send it over to me when you have a moment?"))
        assertFalse(Polish.acceptable("one two three four five six", "seven eight nine ten eleven twelve"))
        assertFalse(Polish.acceptable("hello", ""))
    }

    @Test fun theReplyIsWhatsInsideText() {
        assertEquals("It's fine", Polish.parse("<text>It's fine</text>"))
        assertEquals("cut off", Polish.parse("<text>\ncut off"))
        assertNull(Polish.parse("I can't help with that"))
    }
}
