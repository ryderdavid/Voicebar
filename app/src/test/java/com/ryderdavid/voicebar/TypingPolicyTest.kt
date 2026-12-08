package com.ryderdavid.voicebar

import android.text.InputType
import android.view.inputmethod.EditorInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TypingPolicyTest {
    private val text = InputType.TYPE_CLASS_TEXT
    private val flagged = text or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or InputType.TYPE_TEXT_FLAG_MULTI_LINE or 0x200000
    private val search = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_FULLSCREEN
    private val vocabulary = "were going to the store we're you they all on plane its own a good day how do I find milk parse value".split(' ').map { it.lowercase() }.toSet()
    private fun policy(query: String, type: Int = flagged, options: Int = search, on: Boolean = true) =
        TypingPolicy.decide(type, options, query, on) { it.lowercase() in vocabulary }

    @Test fun theActualSearchFlagsAllowProseAndShowTheStripWithoutLearning() {
        assertEquals(0x2a0001, flagged)
        for (s in listOf("were going", "were going to the store", "Were on the plane", "we're going to the store", "how do I find milk?")) {
            val p = policy(s)
            assertEquals(TypingPolicy.Automatic.SEMANTIC_SEARCH, p.automatic, s)
            assertTrue(p.suggestions, s) // voicebar-u77: NO_SUGGESTIONS no longer hides the strip
            assertFalse(p.learn, s)
            assertFalse(p.smartPunctuation, s)
        }
    }

    /**
     * voicebar-u77: Gemini's composer (a Compose field) sends TYPE_TEXT_FLAG_NO_SUGGESTIONS, as do
     * web forms with spellcheck off. Gboard still shows its strip there; so does Voicebar, but the
     * flag keeps its other meaning: nothing is replaced by itself, nothing is learned.
     */
    @Test fun noSuggestionsFlagShowsTheStripButNeverCorrectsOrLearns() {
        val gemini = text or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or 0x200000
        assertEquals(0x2a4001, gemini)
        for (options in listOf(0, EditorInfo.IME_ACTION_SEND, EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI,
                EditorInfo.IME_FLAG_NO_ENTER_ACTION or EditorInfo.IME_FLAG_NO_FULLSCREEN)) {
            val p = policy("were going", gemini, options)
            assertTrue(p.suggestions, "options=0x${Integer.toHexString(options)}")
            assertEquals(TypingPolicy.Automatic.NONE, p.automatic)
            assertFalse(p.learn)
            assertFalse(p.smartPunctuation)
            assertFalse(p.rechecks(bySwipe = false))
        }
        // a password that also says NO_SUGGESTIONS stays hidden
        for (v in listOf(InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
                InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)) {
            assertFalse(policy("were going", text or v or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, 0).suggestions)
        }
        // an ordinary field keeps everything
        val plain = policy("were going", text or InputType.TYPE_TEXT_FLAG_MULTI_LINE, 0)
        assertTrue(plain.suggestions && plain.learn && plain.smartPunctuation)
    }

    /** voicebar-u77: Gemini's composer is a chat box, so its NO_SUGGESTIONS is ignored there and only there. */
    @Test fun geminiTypesLikeAnyOtherTextBox() {
        val gemini = text or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or 0x200000
        val p = policy("were going", TypingPolicy.fieldType(gemini, "com.google.android.apps.bard"), 0)
        assertTrue(p.suggestions)
        assertEquals(TypingPolicy.Automatic.FULL, p.automatic)
        assertTrue(p.learn)
        assertTrue(p.smartPunctuation)
        // other apps keep the flag's meaning
        val other = policy("were going", TypingPolicy.fieldType(gemini, "com.example.forms"), 0)
        assertEquals(TypingPolicy.Automatic.NONE, other.automatic)
        assertFalse(other.learn)
        // a password in Gemini stays a password
        val pw = text or InputType.TYPE_TEXT_VARIATION_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        assertFalse(policy("were going", TypingPolicy.fieldType(pw, "com.google.android.apps.bard"), 0).suggestions)
        // Gemini's incognito-style "don't learn" request is still honoured
        assertFalse(TypingPolicy.mayLearn(TypingPolicy.fieldType(gemini, "com.google.android.apps.bard"), EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING))
    }

    @Test fun literalAndUncertainQueriesAreNeverRewritten() {
        for (s in listOf("", "were", "were ", "store milk", "were frobnicate", "were going frobnicate", "were going to the sto", "were going Nacre", "were going JSON",
            "\"were going\"", "'were going'", "“were going”", "were going site:example.com", "were going -store",
            "were going example.com", "were going a@b.com", "were going /tmp/file", "were going foo_bar",
            "were going fooBar", "were going v1", "were going -> value", "were going to the store .", "were going ".repeat(50))) {
            assertEquals(TypingPolicy.Automatic.NONE, policy(s).automatic, s)
        }
    }

    @Test fun sensitiveFieldsAndNonSearchNoSuggestionsStayLiteral() {
        for (v in listOf(InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS, InputType.TYPE_TEXT_VARIATION_FILTER,
            InputType.TYPE_TEXT_VARIATION_PERSON_NAME, InputType.TYPE_TEXT_VARIATION_POSTAL_ADDRESS)) {
            val p = policy("were going", text or v)
            assertEquals(TypingPolicy.Automatic.NONE, p.automatic)
            assertFalse(p.suggestions)
            assertFalse(p.learn)
        }
        assertEquals(TypingPolicy.Automatic.NONE, policy("were going", InputType.TYPE_CLASS_NUMBER).automatic)
        assertEquals(TypingPolicy.Automatic.NONE, policy("were going", options = EditorInfo.IME_ACTION_DONE).automatic)
        assertEquals(TypingPolicy.Automatic.NONE, policy("were going", text or InputType.TYPE_TEXT_VARIATION_URI, EditorInfo.IME_ACTION_GO).automatic)
        assertEquals(TypingPolicy.Automatic.SEMANTIC_SEARCH, policy("were going", text or InputType.TYPE_TEXT_VARIATION_URI).automatic)
    }

    @Test fun correctionDisplayAndLearningAreIndependent() {
        val ordinary = policy("were going", text, EditorInfo.IME_ACTION_SEND)
        assertTrue(ordinary.suggestions)
        assertTrue(ordinary.learn)
        assertEquals(TypingPolicy.Automatic.FULL, ordinary.automatic)
        val off = policy("were going", text, EditorInfo.IME_ACTION_SEND, false)
        assertTrue(off.suggestions)
        assertFalse(off.rechecks(bySwipe = false))
        assertTrue(off.rechecks(bySwipe = true)) // gesture reranking is its own feature
        assertFalse(policy("were going", on = false).rechecks(bySwipe = false))
        assertFalse(policy("were going", on = false).rechecks(bySwipe = true))
        val private = policy("were going", text, EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING)
        assertEquals(TypingPolicy.Automatic.FULL, private.automatic)
        assertFalse(private.learn)
    }

    /** voicebar-hbj: "Correct only as you type" — nothing is weighed again once you've moved past it. */
    @Test fun instantOnlyStopsEveryRecheckButKeepsSpaceCorrection() {
        val normal = TypingPolicy.decide(text, 0, "", true, trailing = false) { true }
        assertEquals(TypingPolicy.Automatic.FULL, normal.automatic)
        assertFalse(normal.rechecks(bySwipe = true))
        assertFalse(normal.rechecks(bySwipe = false))
        val searching = TypingPolicy.decide(flagged, search, "were going to the store", true, trailing = false) { it.lowercase() in vocabulary }
        assertFalse(searching.rechecks(bySwipe = true))
        assertTrue(TypingPolicy.decide(text, 0, "", true) { true }.rechecks(bySwipe = true))
    }
}
