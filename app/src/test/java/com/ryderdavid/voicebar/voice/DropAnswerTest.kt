package com.ryderdavid.voicebar.voice

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DropAnswerTest {
    private fun drop(result: String, raw: String, cleaned: String = "") = ClaudeCleanupRequest.dropAnswer(result, cleaned, raw)

    @Test fun anAnswerTheModelAddedGoes() {
        assertEquals("Do you have time tomorrow?", drop("Do you have time tomorrow? Yeah.", "do you have time tomorrow"))
        assertEquals("Can you check the logs?", drop("Can you check the logs? Yes, of course.", "can you check the logs"))
        assertEquals("Is it ready?", drop("Is it ready?\nSure", "is it ready"))
        assertEquals("Is it ready?", drop("Is it ready?\n“YEAH!”", "is it ready"))
        assertEquals("Is it ready?", drop("Is it ready? Sure?", "is it ready"))
        assertEquals("Is it ready?", drop("Is it ready? Yeah? Sure.", "is it ready"))
        assertEquals("Did you say yes?", drop("Did you say yes? YES.", "did you say yes"))
        assertEquals("Did you ask “Is it ready?”", drop("Did you ask “Is it ready?” Yeah.", "did you ask is it ready"))
        assertEquals("<quote>Is it ready?</quote>", drop("<quote>Is it ready? Yeah.</quote>", "<quote>is it ready</quote>"))
    }

    @Test fun anAnswerTheSpeakerSaidStays() {
        assertEquals("That works, right? Yeah.", drop("That works, right? Yeah.", "that works right yeah"))
        assertEquals("Ready? Yes.", drop("Ready? Yes.", "yes", cleaned = "Ready?"))
        assertEquals("Ready?\nYeah!", drop("Ready?\nYeah!", "um", cleaned = "Ready? Yeah."))
        assertEquals("Is it ready? Yeah.", drop("Is it ready? Yeah. Sure.", "is it ready yeah um"))
        assertEquals("Did you say yes? Yes!", drop("Did you say yes? Yes!", "did you say yes yes"))
        assertEquals("Sure? Sure.", drop("Sure? Sure.", "sure sure"))
        assertEquals("Ready? Yeah.", drop("Ready? Yeah.", "ready no sorry yeah"))
        assertEquals("Is it ready?\nSure.", drop("Is it ready?\nSure.", "is it ready question mark new line sure"))
        assertEquals("Is it ready? <quote>Yeah.</quote>", drop("Is it ready? <quote>Yeah.</quote> Sure.", "is it ready <quote>yeah</quote>"))
    }

    @Test fun mixedRepliesThatCannotBeTrimmedSafelyAreRejected() {
        assertNull(drop("Ready? Yeah. Sure.", "ready sure"))
        assertEquals("Ready? Yeah.", drop("Ready? Yeah. Yeah.", "ready yeah"))
    }

    @Test fun realWordsAfterAQuestionStay() {
        assertEquals("Can you come? Sure, I'll bring the kids.", drop("Can you come? Sure, I'll bring the kids.", "can you come"))
        assertEquals("Why is it slow? Something's off.", drop("Why is it slow? Something's off.", "why is it slow"))
        assertEquals("No question here. Yeah.", drop("No question here. Yeah.", "no question here"))
        assertEquals("Is it ready?\nAre you sure?", drop("Is it ready?\nAre you sure?", "is it ready are you sure"))
        assertEquals("Is it ready?", drop("Is it ready?", "is it ready"))
    }
}
