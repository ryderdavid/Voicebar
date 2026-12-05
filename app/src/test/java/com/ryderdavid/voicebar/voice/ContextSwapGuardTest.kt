package com.ryderdavid.voicebar.voice

import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Test

/** voicebar-c6c: a word heard right isn't traded for a different word on screen. */
class ContextSwapGuardTest {
    private val screen = "Kitchen remodel\nWe could turn the garage into a gym\nWhat about the den?"

    private fun keep(reply: String, raw: String, context: String = screen, cleaned: String = "") =
        ContextSwapGuard.keep(reply, cleaned, raw, context)

    @Test fun aWordTakenFromTheScreenForADifferentSpokenWordGoesBack() {
        val k = keep("Let's paint the garage first.", "let's paint the den first", context = "Thinking about the garage")
        assertEquals("Let's paint the den first.", k.text)
        assertEquals(listOf("garage" to "den"), k.undone)
    }

    @Test fun bothWordsSaidStayInTheOrderSaid() {
        assertEquals("The garage and the den need work.",
            keep("The garage and the garage need work.", "the garage and the den need work").text)
        assertEquals("The garage and the den need work.",
            keep("The den and the garage need work.", "the garage and the den need work").text)
    }

    @Test fun aSoundAlikeNameFromTheScreenStays() {
        assertEquals("I emailed Shawn.", keep("I emailed Shawn.", "I emailed Sean", "Shawn Miller").text)
        assertEquals("Check Fastmail.", keep("Check Fastmail.", "check fast snail", "Fastmail inbox").text)
        assertEquals("It's on GitHub.", keep("It's on GitHub.", "it's on get hub", "GitHub pull request").text)
        assertEquals("Ask Siona.", keep("Ask Siona.", "ask Shona", "Siona").text)
    }

    @Test fun aSpokenCorrectionStays() {
        assertEquals("The garage.", keep("The garage.", "the den no wait the garage").text)
        assertTrue(keep("The garage.", "the den sorry garage").undone.isEmpty())
    }

    @Test fun ordinaryCleanupIsLeftAlone() {
        val reply = "So, what about the den? I think it works."
        assertEquals(reply, keep(reply, "so um what about the den question mark I think it works").text)
        assertEquals("Meet at 5.", keep("Meet at 5.", "meet at five", "garage 5").text)
    }

    @Test fun aWordNotOnTheScreenIsLeftToTheOtherChecks() {
        assertEquals("Let's paint the attic.", keep("Let's paint the attic.", "let's paint the den").text)
    }

    @Test fun nothingOnScreenChangesNothing() {
        assertEquals("Let's paint the garage.", keep("Let's paint the garage.", "let's paint the den", context = "").text)
    }

    @Test fun capitalizationFollowsTheReply() {
        assertEquals("Den first, then the rest.", keep("Garage first, then the rest.", "den first then the rest").text)
        assertEquals("Then the den.", keep("Then the garage.", "then the den", cleaned = "").text)
        // recognition capitalized after a pause; mid-sentence in the reply it's lowercase
        assertEquals("We should paint the den today.", keep("We should paint the garage today.", "We should paint the. Den today.").text)
    }

    @Test fun theFieldsTextCountsAsContext() {
        assertEquals("the den", ClaudeCleanupRequest.keepSpoken("the garage", "", "the den", "", Around("We cleared out the garage and ", ""), "Claude"))
    }

    @Test fun theScreenPromptSaysAWordOnScreenIsNoReasonToChangeOne() {
        assertTrue("\"den\" with \"garage\"" in ClaudeCleanupRequest.SCREEN)
        assertTrue("reorder" in ClaudeCleanupRequest.SCREEN)
    }
}
