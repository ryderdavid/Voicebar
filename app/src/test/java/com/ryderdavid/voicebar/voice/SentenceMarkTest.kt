package com.ryderdavid.voicebar.voice

import kotlin.test.Test
import kotlin.test.assertEquals

/** voicebar-67q: the smart period's own choice between a period and a question mark. */
class SentenceMarkTest {
    private fun check(mark: Char, vararg sentences: String) {
        val wrong = sentences.filter { SentenceMark.choose(it) != mark }
        assertEquals(emptyList(), wrong, "should end with $mark")
    }

    @Test fun questions() = check('?',
        "What time is it", "where are you", "Why not", "how about tomorrow", "Which one", "who's coming",
        "Can you send it", "Is it raining", "do you want pizza", "Are we still on", "Did Sam call", "Is John coming",
        "Don't you think so", "Could you help me with this", "Would anyone mind", "Have you eaten", "Has the package arrived",
        "Hey Sam, are you coming", "So what do you think", "Last night, did you see it", "OK, can we go",
        "You're coming, right", "It's cold, isn't it", "Coming or not", "anyone free tonight", "Any idea", "Want to grab lunch",
        "When are you home", "when you get home, can you call me")

    @Test fun statements() = check('.',
        "I'm on my way", "That was a Greek god", "What a day", "How nice", "Do it now", "Do the dishes", "Have a good day",
        "Will do", "Could be", "Would love to", "Can't wait", "I wonder if he left", "I don't know what happened",
        "When you get home, call me", "Whatever", "Thanks", "See you soon", "Have fun", "Must be nice", "Ok")

    @Test fun theSentenceIsWhatFollowsTheLastEnd() {
        assertEquals("are you coming", SentenceMark.sentence("Looked good! But late. are you coming"))
        assertEquals("is it 3.5 now", SentenceMark.sentence("Done.\nis it 3.5 now"))
        assertEquals("", SentenceMark.sentence(""))
    }
}
