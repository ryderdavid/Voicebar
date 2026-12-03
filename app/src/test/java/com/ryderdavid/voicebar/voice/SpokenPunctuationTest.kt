package com.ryderdavid.voicebar.voice

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** voicebar-lhm: spoken punctuation becomes the mark as it's said, once, and never leaks as words. */
class SpokenPunctuationTest {
    /** What would be typed with no cleanup at all (or shown live). */
    private fun say(heard: String) = SpokenFormat.render(SpokenFormat.mark(heard))

    @Test fun theMarkReplacesTheWords() {
        assertEquals("Are you going to the store at 5:00?", say("Are you going to the store at 5:00 question mark"))
        assertEquals("That's great!", say("That's great exclamation point"))
        assertEquals("Eggs, milk, bread.", say("Eggs comma milk comma bread period"))
        assertEquals("Note: bring cash; it's cash only.", say("Note colon bring cash semicolon it's cash only full stop"))
    }

    @Test fun theRecognizersPunctuationIsReplacedNotDoubled() {
        // it heard the question already, and the pause made the spoken mark its own sentence
        assertEquals("Are you going to the store at 5:00?", say("Are you going to the store at 5:00? Question mark."))
        assertEquals("Are you going to the store at 5:00?", say("Are you going to the store at 5:00. Question mark."))
        assertEquals("Are you coming? See you there.", say("Are you coming? Question mark. See you there."))
        // a period never replaces the question it follows
        assertEquals("Are you coming?", say("Are you coming? Period."))
        assertEquals("I'll be there at 5. See you then.", say("I'll be there at 5 period see you then."))
    }

    @Test fun lineBreaks() {
        assertEquals("Eggs\nMilk", say("Eggs new line milk"))
        assertEquals("Hi there.\n\nThanks for coming.", say("Hi there. New paragraph. Thanks for coming."))
    }

    @Test fun theWordItselfStaysAWord() {
        assertEquals("We studied the Victorian period.", say("We studied the Victorian period."))
        assertEquals("There's a question mark over the deal.", say("There's a question mark over the deal."))
        assertEquals("It took a period of time", say("It took a period of time"))
        assertEquals("I love the Oxford comma", say("I love the Oxford comma"))
        assertEquals("They launched a new line of shoes", say("They launched a new line of shoes"))
        assertEquals("type the word period", say("type the word literal period"))
    }

    @Test fun shownAsTheMarkWhileStillTalking() {
        val tagged = SpokenFormat.mark("are you coming question mark")
        assertEquals("are you coming?", SpokenFormat.render(tagged, final = false))
    }

    @Test fun aModelThatKeptTheTagOrWroteTheWordBothCome_outRight() {
        assertEquals("Are you coming?", SpokenPunctuation.render("Are you coming<question_mark>"))
        assertEquals("Are you coming? See you.", SpokenPunctuation.render("Are you coming? <question_mark> see you."))
        assertEquals("We studied the Victorian period.", SpokenFormat.render("We studied the Victorian period."))
    }

    @Test fun leftoverWordsAreCaughtBeforeTyping() {
        // what a cleanup (or AssemblyAI) might hand back with the words still in it
        assertEquals("Are you going to the store at 5:00?", SpokenFormat.render("Are you going to the store at 5:00? Question mark."))
        assertEquals("Are you going to the store at 5:00?", SpokenFormat.render("Are you going to the store at 5:00 question mark"))
        assertEquals("Are you coming? See you there.", SpokenFormat.render("Are you coming? Question mark. See you there."))
        assertEquals("Wow!", SpokenFormat.render("Wow. Exclamation point."))
        assertEquals("Are you coming?", SpokenFormat.render("Are you coming? Period."))
        // the word, where it is one
        assertEquals("There's a big question mark.", SpokenFormat.render("There's a big question mark."))
        assertEquals("The question mark key is broken.", SpokenFormat.render("The question mark key is broken."))
        assertEquals("Question mark", SpokenFormat.render("Question mark"))
        assertEquals("That's final. Period.", SpokenFormat.render("That's final. Period."))
        assertEquals("Really? Period dramas are great.", SpokenFormat.render("Really? Period dramas are great."))
    }

    @Test fun withQuotesAndParentheses() {
        assertEquals("She said \"it's long.\" Then left.", say("She said quote it's long period end quote then left."))
        assertEquals("Meet at noon (or one).", say("Meet at noon open paren or one close paren period"))
        assertEquals("She asked \"why?\"", say("She asked quote why question mark end quote"))
    }

    @Test fun aQuoteIsNeverDoubled() {
        // a model that added its own quotation marks inside or around the quote tags
        assertEquals("She said \"it's long\" and left", SpokenFormat.render("She said <quote>\"it's long\"</quote> and left"))
        assertEquals("She said \"it's long\" and left", SpokenFormat.render("She said \"<quote>it's long</quote>\" and left"))
        assertEquals("She said \"it's long.\" Then left.", SpokenFormat.render("She said <quote>“it's long.”</quote> Then left."))
        // two quotes in a row stay two quotes
        assertEquals("\"yes\" \"no\"", SpokenFormat.render("<quote>yes</quote> <quote>no</quote>"))
    }

    @Test fun punctuationDoesntStopAssemblyAI() {
        assertFalse(SpokenFormat.hasFormatting("are you coming question mark"))
        assertTrue(SpokenFormat.hasFormatting("she said quote hi end quote"))
    }

    @Test fun theCleanupCheckDoesntCountTheTagsAsWordsLeftOut() {
        val raw = SpokenFormat.mark("are you going to the store at five question mark")
        assertEquals(null, CleanupGuard.problem("Are you going to the store at 5?", "", raw))
    }
}
