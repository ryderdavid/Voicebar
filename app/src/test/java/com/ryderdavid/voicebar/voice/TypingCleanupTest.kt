package com.ryderdavid.voicebar.voice

import org.junit.Test
import kotlin.test.*

class TypingCleanupTest {
    @Test fun sendsLiteralDraftTextWithoutJsonEscapeCharacters() {
        val draft = "Visit https://example.com/path and say \"Café\""
        assertEquals("<before>\nEarlier sentence.\n</before>\n<preservedWords>\nVoiceBar\n</preservedWords>\n<draft>\n$draft\n</draft>",
            TypingCleanup.user(draft, listOf("VoiceBar"), "Earlier sentence."))
    }
    @Test fun returnsWholeCleanedSentenceWithoutCandidateOrGrammarGates() {
        val source = "I signed in but in future your should try to do it"
        val cleaned = source.replace("your should", "you should")
        val plan = assertNotNull(TypingCleanup.parse(source, "<text>$cleaned</text>"))
        assertEquals(cleaned, plan.after)
        assertEquals(listOf("you"), plan.ranges.map { cleaned.substring(it) })
        assertEquals("What's your status?", TypingCleanup.parse("what  your status", "<text>What's your status?</text>")?.after)
    }
    @Test fun acceptsFormattingAndSplitWordRepairsAndFlashesChangedWordsOnly() {
        for ((old, new, flash) in listOf(
            Triple("Worm until this is solved", "Work until this is solved", listOf("Work")),
            Triple("I s ready now", "It's ready now", listOf("It's")),
            Triple("hello  there", "hello there", listOf("there")),
            Triple("Please send a massage today", "Please send a message today", listOf("message")))) {
            assertEquals(flash, TypingCleanup.changedWords(old, new).map { new.substring(it) })
        }
    }
    @Test fun aReplyThatHandsBackTheContextHasItCutNotTypedTwice() {
        // voicebar-j57: seen in the Claude app, the earlier text went into the field a second time
        val context = "Looked good! But it didn't start with an acknowledgement of what I was asking for,"
        val draft = "it just silently went rigth into the working card."
        val reply = "<text>Looked good! But it didn't start with an acknowledgement of what I was asking for, it just silently went right into the working card.</text>"
        assertEquals("it just silently went right into the working card.", TypingCleanup.parse(draft, reply, context)?.after)
        // the context handed back with a change of its own can't be cut cleanly: nothing goes in
        val edited = "<text>Looked good! But it didn't start with an acknowledgment of what I was asking for, it just silently went right into the working card.</text>"
        assertNull(TypingCleanup.parse(draft, edited, context))
        // and without the context to compare, it's far too many words for a typo fix
        assertNull(TypingCleanup.parse(draft, reply))
    }
    @Test fun aDraftThatStartsAsTheContextEndedKeepsItsWords() {
        assertEquals("That is it, realy done.".replace("realy", "really"),
            TypingCleanup.parse("That is it, realy done.", "<text>That is it, really done.</text>", "I told him that is it")?.after)
    }
    @Test fun aCleanupMayAddLittleWordsAndSplitJoinedOnesButNotNewContent() {
        assertEquals("this is a test", TypingCleanup.parse("thisisatest", "<text>this is a test</text>")?.after)
        assertEquals("I'm going to the store now", TypingCleanup.parse("going store now", "<text>I'm going to the store now</text>")?.after)
        assertNull(TypingCleanup.parse("send it", "<text>Sure, I can send it to you right away today</text>"))
    }
    @Test fun refusesIncompleteEnvelopeEmptyReplyAndRunawayExpansion() {
        assertNull(TypingCleanup.parse("Some words", "Here is advice instead"))
        assertNull(TypingCleanup.parse("Some words", "<text>Some words"))
        assertNull(TypingCleanup.parse("Some words", "<text></text>"))
        assertNull(TypingCleanup.parse("Some words", "<text>${"extra ".repeat(80)}</text>"))
        assertNull(TypingCleanup.parse("Some words", "<text>Some words</text>"))
        assertEquals("Some words", TypingCleanup.cleaned("<text>Some words</text>"))
    }
    @Test fun acceptsTheFinalCompleteCleanupInsteadOfItsDiscardedDraft() {
        val reply = "<text>Same me the address when you can</text>\nWait, the intended word is Send.\n<text>Send me the address when you can</text>"
        assertEquals("Send me the address when you can", TypingCleanup.parse("Sane me the address when you can", reply)?.after)
        assertNull(TypingCleanup.cleaned("<text>Earlier draft</text>\n<text>Unfinished revision"))
        assertNull(TypingCleanup.cleaned("<text>Nested <text>fragment</text></text>"))
    }
    @Test fun punctuationSeparatesClausesAndKeepsSpacesOutsideTheTarget() {
        val s = "First sentence. Next clause, still typing"
        val parts = TypingCleanup.segments(s, s.length)
        assertEquals(listOf("First sentence.", "Next clause,", "still typing"), parts.map { it.text })
        assertEquals(listOf(true, true, false), parts.map { it.complete })
        assertEquals("Visit example.com now", TypingCleanup.segments("Visit example.com now", 21).single().text)
    }
    @Test fun completedTargetSurvivesOnlyAppendOnlyTyping() {
        val target = TypingCleanup.Segment(0, "Your should try.", true)
        val append = "Your should try. Next sentence"
        assertNotNull(target.range(append, append.length))
        assertNull(target.range("You should try. Next sentence", 28))
        assertNull(target.range("Your should try.com", 19))
        assertNull(target.copy(complete = false).range(append, append.length))
    }
    @Test fun boundedWindowsNeverTreatATruncatedSentenceAsAWholeSentence() {
        val tail = "tail of previous sentence. Whole next sentence"
        assertEquals(listOf("Whole next sentence"), TypingCleanup.segments(tail, tail.length + 50).map { it.text })
    }

    @Test fun phraseTakesOnlyRecentCompletedWordsWithEvidenceOfASlip() {
        fun phrase(t: String) = TypingPhrase.target(t, t.length) { !it.equals("hime", true) }?.text
        assertEquals("want to go back there hime", phrase("First sentence. I really want to go back there hime "))
        assertEquals("your should try", phrase("your should try "))
        assertEquals("try  again", phrase("try  again "))
        assertNull(phrase("I want to go home "))
        assertNull(phrase("I want to go hime"))
        assertNull(phrase("Something at https://example.com "))
        assertNull(phrase("Open quote \"with all these words ending in hime "))
    }
}
