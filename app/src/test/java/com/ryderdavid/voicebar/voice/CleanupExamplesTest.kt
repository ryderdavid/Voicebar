package com.ryderdavid.voicebar.voice

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** voicebar-495c.10: the speaker's hand fixes to dictations, shown to the cleanup as examples. */
class CleanupExamplesTest {
    private fun tmp() = File.createTempFile("examples", ".json").apply { delete(); deleteOnExit() }

    @Test fun whatTheDictationWasLeftAsIsFoundInTheField() {
        val typed = "I'm gonna push the swap file up to eight gigabytes."
        val field = "Hi team. I'm going to push the swap file up to 8 GB. Thanks"
        assertEquals("I'm going to push the swap file up to 8 GB.", Corrections.kept(typed, field))
        assertNull(Corrections.kept(typed, "Something else entirely"), "rewritten or gone: nothing kept")
    }

    @Test fun onlyRealFixesAreRemembered() {
        val ex = CleanupExamples(tmp())
        assertFalse(ex.note("Hello there.", "Hello  there. "), "spacing alone isn't a fix")
        assertTrue(ex.note("Hello there.", "Hello there!"))
        assertEquals(1, ex.all().size)
    }

    @Test fun aLaterLookAtTheSameDictationReplacesItsExample() {
        val ex = CleanupExamples(tmp())
        ex.note("one two three", "one 2 three")
        ex.note("one two three", "one 2 3")
        assertEquals(listOf(CleanupExamples.Example("one two three", "one 2 3")), ex.all())
    }

    @Test fun theNewestAreKeptAndSavedAndTheLatestFewGoToThePrompt() {
        val f = tmp()
        val ex = CleanupExamples(f)
        repeat(CleanupExamples.MAX + 5) { ex.note("typed $it", "kept $it") }
        val again = CleanupExamples(f).all()
        assertEquals(CleanupExamples.MAX, again.size)
        assertEquals("typed 5", again.first().typed, "the oldest go first")
        val prompt = CleanupExamples(f).promptSection()
        assertTrue(prompt.contains("kept ${CleanupExamples.MAX + 4}") && !prompt.contains("kept ${CleanupExamples.MAX - 2}\""), prompt)
        assertEquals("", CleanupExamples(tmp()).promptSection(), "none: nothing added to the prompt")
    }

    @Test fun otherTextIsNotAFixAndOneSavedEarlierGoes() {
        val typed = "Put the chairs in the hall before the guests arrive."
        val other = "The caterer needs the key. Put the boxes in the van, and sweep the hall before the music and the guests arrive at the gate."
        val f = tmp()
        assertFalse(CleanupExamples(f).note(typed, other))
        f.writeText("""[{"typed":"$typed","kept":"$other"},{"typed":"Hello there.","kept":"Hello there!"}]""")
        assertEquals(listOf(CleanupExamples.Example("Hello there.", "Hello there!")), CleanupExamples(f).all())
    }
}
