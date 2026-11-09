package com.ryderdavid.voicebar.voice

import kotlin.test.Test
import kotlin.test.assertEquals

class DropAnswerTest {
    private fun drop(result: String, raw: String, cleaned: String = "") = ClaudeCleanupRequest.dropAnswer(result, cleaned, raw)

    @Test fun anAnswerTheModelAddedGoes() {
        assertEquals("Do you have time tomorrow?", drop("Do you have time tomorrow? Yeah.", "do you have time tomorrow"))
        assertEquals("Can you check the logs?", drop("Can you check the logs? Yes, of course.", "can you check the logs"))
        assertEquals("Is it ready?", drop("Is it ready?\nSure", "is it ready"))
    }

    @Test fun anAnswerTheSpeakerSaidStays() {
        assertEquals("That works, right? Yeah.", drop("That works, right? Yeah.", "that works right yeah"))
        assertEquals("Ready? Yes.", drop("Ready? Yes.", "yes", cleaned = "Ready?"))
    }

    @Test fun realWordsAfterAQuestionStay() {
        assertEquals("Can you come? Sure, I'll bring the kids.", drop("Can you come? Sure, I'll bring the kids.", "can you come"))
        assertEquals("Why is it slow? Something's off.", drop("Why is it slow? Something's off.", "why is it slow"))
        assertEquals("No question here. Yeah.", drop("No question here. Yeah.", "no question here"))
    }
}
