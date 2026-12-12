package com.ryderdavid.voicebar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class KeyFixesContextTest {
    @Test fun illIsIllOnlyAfterALinkingWord() {
        assertEquals("I'll", KeyFixes.inContext("ill", ""))
        assertEquals("I'll", KeyFixes.inContext("ill", "Sure. "))
        assertEquals("I'll", KeyFixes.inContext("ill", "and "))
        assertEquals("I'll", KeyFixes.inContext("Ill", "Yes, "))
        assertNull(KeyFixes.inContext("ill", "she was "))
        assertNull(KeyFixes.inContext("ill", "I feel "))
        assertNull(KeyFixes.inContext("ill", "the mentally "))
    }

    @Test fun itsIsItsAfterAClauseWord() {
        assertEquals("it's", KeyFixes.inContext("its", "I think "))
        assertEquals("It's", KeyFixes.inContext("Its", ""))
        assertEquals("it's", KeyFixes.inContext("its", "because "))
        assertNull(KeyFixes.inContext("its", "the dog wagged "))
        assertNull(KeyFixes.inContext("its", "and "))
    }

    @Test fun letsAtTheStart() {
        assertEquals("Let's", KeyFixes.inContext("Lets", ""))
        assertEquals("let's", KeyFixes.inContext("lets", "so "))
        assertNull(KeyFixes.inContext("lets", "he "))
    }

    @Test fun capitalIEvenWithTheApostrophe() {
        assertEquals("I'm", KeyFixes.fix("i'm"))
        assertEquals("I’ll", KeyFixes.fix("i’ll"))
        assertEquals("y'all", KeyFixes.fix("yall"))
    }
}
