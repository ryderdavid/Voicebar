package com.ryderdavid.voicebar.voice

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** voicebar-16o: a cleanup that leaves out part of what was said is never typed. Synthetic text only. */
class CleanupGuardTest {
    companion object {
        /** About 740 characters of dictation over several pauses, the size of the reported one. */
        val LONG_RAW = listOf(
            "so I was looking at the kitchen remodel estimate this morning and um the cabinet line is way higher than we talked about",
            "the contractor said the lumber prices went up again but I think we should ask for an itemized breakdown before we sign anything",
            "also the tile they picked for the backsplash is not the one we chose in the showroom so somebody needs to call them about that",
            "and uh I can stop by on Thursday after work if that helps, otherwise Saturday morning is open for me",
            "the inspector also wants the electrical permit posted near the panel before the drywall goes up so please remind them about the permit when you call",
            "let me know what you think and whether your brother still wants to borrow the trailer next weekend",
        ).joinToString(" ")

        /** About 180 characters: a clean first stretch, and the rest gone. */
        const val SHORT_REPLY = "So I was looking at the kitchen remodel estimate this morning, and the cabinet line is way higher than we talked about. " +
            "The contractor said the lumber prices went up again."
    }

    @Test fun theReportedSizesReproduce() {
        assertTrue(LONG_RAW.length in 700..780, "${LONG_RAW.length}")
        assertTrue(SHORT_REPLY.length in 160..200, "${SHORT_REPLY.length}")
    }

    @Test fun aReplyThatKeepsOnlyTheStartIsRejected() {
        val why = assertNotNull(CleanupGuard.problem(SHORT_REPLY, "", LONG_RAW))
        assertTrue(why.startsWith("left out "), why)
        // and the same after a pause, with the first part already cleaned
        val firstStretch = "So I was looking at the kitchen remodel estimate this morning, and the cabinet line is way higher than we talked about."
        val rest = LONG_RAW.substringAfter("talked about ")
        assertNotNull(CleanupGuard.problem(firstStretch, firstStretch, rest), "the reply dropped everything said since the pause")
        assertNotNull(CleanupGuard.problem(rest, firstStretch, rest), "the reply dropped the part cleaned at the pause")
    }

    @Test fun aFaithfulCleanupPasses() {
        val cleaned = "So I was looking at the kitchen remodel estimate this morning, and the cabinet line is way higher than we talked about. " +
            "The contractor said the lumber prices went up again, but I think we should ask for an itemized breakdown before we sign anything. " +
            "Also, the tile they picked for the backsplash is not the one we chose in the showroom, so somebody needs to call them about that. " +
            "I can stop by on Thursday after work if that helps; otherwise, Saturday morning is open for me. " +
            "The inspector also wants the electrical permit posted near the panel before the drywall goes up, so please remind them about the permit when you call. " +
            "Let me know what you think and whether your brother still wants to borrow the trailer next weekend."
        assertNull(CleanupGuard.problem(cleaned, "", LONG_RAW))
    }

    @Test fun aSameSizeSubstituteOrALostMiddleClauseIsRejected() {
        val substitute = "Kitchen quote looks high. Lumber costs rose, so request itemization. Tile was wrong; call them. " +
            "I'm free Thursday evening or Saturday morning. Also ask whether your brother needs the trailer next weekend, and tell me your thoughts on all of it."
        assertNotNull(CleanupGuard.problem(substitute, "", LONG_RAW), "different words, any length")
        val lostClause = "So I was looking at the kitchen remodel estimate this morning, and the cabinet line is way higher than we talked about. " +
            "The contractor said the lumber prices went up again, but I think we should ask for an itemized breakdown before we sign anything. " +
            "I can stop by on Thursday after work if that helps; otherwise, Saturday morning is open for me. " +
            "The inspector also wants the electrical permit posted near the panel before the drywall goes up, so please remind them about the permit when you call. " +
            "Let me know what you think and whether your brother still wants to borrow the trailer next weekend."
        assertNotNull(CleanupGuard.problem(lostClause, "", LONG_RAW), "the backsplash sentence went missing")
    }

    @Test fun ordinaryEditsPass() {
        // fillers, false starts and repeated words where two stretches meet
        assertNull(CleanupGuard.problem("I think we should go.", "", "um I I think uh we should we should go"))
        // spoken corrections
        assertNull(CleanupGuard.problem("Meet on Wednesday.", "", "meet on tuesday no wait wednesday"))
        assertNull(CleanupGuard.problem("Why is Podcasts the only option for Create?", "",
            "why is create the only option for or sorry why is podcasts the only option for create"))
        assertNull(CleanupGuard.problem("Meet on Wednesday.", "Meet on Tuesday.", "no wait wednesday"))
        // spoken punctuation, numbers as digits, a misheard name, joined words
        assertNull(CleanupGuard.problem("Call me at 555-1234, okay?", "", "call me at five five five one two three four comma okay question mark"))
        assertNull(CleanupGuard.problem("Check Fastmail and GitHub by 3:30.", "", "check fast snail and get hub by three thirty"))
        assertNull(CleanupGuard.problem("Send the email.", "", "send the e mail"))
        // tags kept, words cleaned inside them
        assertNull(CleanupGuard.problem("We watched <title>the lord of the rings</title>.", "", "we watched <title> the lord of the rings </title>"))
        // a stray word or two before sending, a short dictation
        assertNull(CleanupGuard.problem("Running late.", "", "okay running late so yeah send"))
        assertNull(CleanupGuard.problem("Done.", "", "first"))
    }

    @Test fun aCorrectionWordDoesNotLicenseDroppingAParagraph() {
        val raw = "actually " + LONG_RAW
        assertNotNull(CleanupGuard.problem(SHORT_REPLY, "", raw))
        // several correction words: each covers only the few words before it, and only so many in all
        val peppered = LONG_RAW.replace(" but I think ", " actually I think ").replace(" so somebody ", " sorry somebody ")
            .replace(" otherwise ", " I mean otherwise ")
        assertNotNull(CleanupGuard.problem(SHORT_REPLY, "", peppered))
        // a "scratch that" removes the sentence before it, not the rest of the message
        assertNull(CleanupGuard.problem("Bring the blue folder.", "", "bring the red binder scratch that bring the blue folder"))
        assertNotNull(CleanupGuard.problem("Bring the blue folder.", "", "bring the blue folder scratch that " + LONG_RAW.substringAfter("talked about ")))
    }

    @Test fun nothingSaidIsNeverAProblem() {
        assertNull(CleanupGuard.problem("", "", ""))
        assertNull(CleanupGuard.problem("Hi.", "", "um uh"))
        assertEquals(4, CleanupGuard.base(0))
    }
}
