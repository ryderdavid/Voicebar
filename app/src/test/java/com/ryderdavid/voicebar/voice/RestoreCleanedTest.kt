package com.ryderdavid.voicebar.voice

import kotlin.test.assertEquals
import org.junit.Test

/** voicebar-iwv: a reply with only the words said since the pause gets the part cleaned at the pause back. */
class RestoreCleanedTest {
    private val cleaned = "As for number two, did Hermes actually improve the skills in any meaningful way? " +
        "As for number three, up to three attempts, keeping the best."
    private val raw = "as for number four I'm not fully sure I understand but if it's in support of improving performance " +
        "and fixing issues then I support it"
    private val tail = "As for number four, I'm not fully sure I understand, but if it's in support of improving performance " +
        "and fixing issues, then I support it."

    @Test fun aReplyWithOnlyTheNewWordsGetsTheCleanedPartBackInFront() {
        assertEquals("$cleaned $tail", ClaudeCleanupRequest.restoreCleaned(tail, cleaned, raw, "Claude"))
        assertEquals(null, ClaudeCleanupRequest.rejection("$cleaned $tail", cleaned, raw, "Claude"))
    }

    @Test fun aWholeReplyIsLeftAlone() {
        assertEquals("$cleaned $tail", ClaudeCleanupRequest.restoreCleaned("$cleaned $tail", cleaned, raw, "Claude"))
    }

    @Test fun aReplyThatAlsoLostNewWordsIsStillRefused() {
        val short = "As for number four, I support it."
        assertEquals(short, ClaudeCleanupRequest.restoreCleaned(short, cleaned, raw, "Gemma"))
    }

    @Test fun withNothingCleanedEarlierNothingChanges() {
        assertEquals(tail, ClaudeCleanupRequest.restoreCleaned(tail, "", raw, "Claude"))
    }

    @Test fun thePromptSaysToStartWithTheCleanedPart() {
        assert("starting with the cleaned part (never only the new words)" in ClaudeCleanupRequest.SYSTEM)
    }
}
