package com.ryderdavid.voicebar

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** voicebar-bw3: which words get a red underline, and which lose one. */
class MisspellMarksTest {
    private val words = setOf("i", "saw", "the", "cat", "we", "can", "meet", "at", "cafe", "today", "ten", "tea", "then")
    private fun known(w: String) = w.lowercase() in words
    private fun plan(before: String, after: String = "", marked: Set<Int> = emptySet()) =
        MisspellMarks.plan(before, after, { it.first in marked }, { w, r -> MisspellMarks.wordDoubtful(w, before, r.first, ::known) })

    @Test fun aWordNotInTheDictionaryIsUnderlined() {
        assertEquals(listOf(6..8), plan("I saw teh cat ").mark)
    }

    @Test fun theWordBeingTypedWaits() {
        assertTrue(plan("I saw teh").mark.isEmpty(), "the cursor's still at its end")
        assertTrue(plan("I saw te", after = "h cat").mark.isEmpty(), "the cursor's inside it")
        assertTrue(plan("I saw teh", after = " cat").mark.isEmpty(), "the cursor's at its end, text after")
        assertEquals(listOf(6..8), plan("I saw teh ", after = "cat").mark)
    }

    @Test fun anUnderlineGoesOnceTheWordIsFixed() {
        val p = plan("I saw the cat ", marked = setOf(6))
        assertEquals(listOf(6..8), p.clear)
        assertTrue(p.mark.isEmpty())
        // even with the cursor still at its end
        assertEquals(listOf(6..8), plan("I saw the", marked = setOf(6)).clear)
        // but not while the word runs on past the cursor
        assertTrue(plan("I saw th", after = "e cat", marked = setOf(6)).clear.isEmpty())
    }

    @Test fun anUnderlinedWordStillWrongKeepsIt() {
        assertTrue(plan("I saw tehh cat ", marked = setOf(6)).empty)
    }

    @Test fun namesAbbreviationsAndSingleLettersAreLeftAlone() {
        assertTrue(plan("we can meet Siona at the cafe ").mark.isEmpty())
        assertTrue(plan("we can meet at NASA today ").mark.isEmpty())
        assertTrue(plan("I saw x cat ").mark.isEmpty())
        // a capital starting a sentence is no name
        assertEquals(listOf(7..9), plan("I saw. Teh cat ").mark)
    }

    @Test fun formattedTextIsLeftAlone() {
        val p = MisspellMarks.plan("I saw teh cat ", "", { false }, { w, _ -> !known(w) }, styled = { it.first == 6 })
        assertTrue(p.empty)
    }

    @Test fun fixesComeFewestEditsFirstInTheWordsCase() {
        // (candidates arrive most used first; a closer one moves ahead of a more used one)
        assertEquals(listOf("the", "ten", "tea"), MisspellMarks.fixes("teh", listOf("then", "the", "ten", "tea")))
        assertEquals(listOf("The", "Ten"), MisspellMarks.fixes("Teh", listOf("the", "ten"), n = 2))
        assertEquals(1, MisspellMarks.distance("teh", "the"))
        assertFalse(MisspellMarks.fixes("teh", listOf("teh")).contains("teh"))
    }
}
