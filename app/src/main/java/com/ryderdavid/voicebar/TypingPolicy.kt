package com.ryderdavid.voicebar

import android.text.InputType
import android.view.inputmethod.EditorInfo

/**
 * Field hints govern what the keyboard does by itself; a narrowly recognized prose search may still
 * be corrected.
 *
 * TYPE_TEXT_FLAG_NO_SUGGESTIONS does not hide the strip (voicebar-u77). Apps set it to stop
 * autocorrect (Gemini's composer, web forms with spellcheck off), and Gboard still shows its
 * suggestions there. Here the flag stops automatic replacement, learning and the double-space
 * period, while words stay one tap away. Only fields whose text must not show up as candidates
 * (passwords, non-text, and the other [sensitive] variations) or literal web addresses hide it.
 */
object TypingPolicy {
    const val MAX_QUERY_CHARS = 256

    /**
     * voicebar-u77: chat apps whose message box says NO_SUGGESTIONS although it takes ordinary
     * sentences. There the flag is ignored and typing works as in any other text box: words are
     * corrected, learned, and two spaces make a period. Gemini's composer is the known case.
     */
    val CHAT_APPS = setOf("com.google.android.apps.bard")

    /** The field's input type with a chat app's mistaken NO_SUGGESTIONS taken off. */
    fun fieldType(type: Int, pkg: String?): Int =
        if (pkg in CHAT_APPS) type and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS.inv() else type
    enum class Automatic { NONE, FULL, SEMANTIC_SEARCH }
    data class Decision(
        /** The strip offers words (completions, predictions, swipe alternatives); nothing is applied without a tap. */
        val suggestions: Boolean, val automatic: Automatic, val learn: Boolean,
        val swipeRecheck: Boolean, val swipeContext: Boolean,
        /** Words may still change after you've moved past them (off: "Correct only as you type"). */
        val trailing: Boolean = true,
        /** Prose conveniences that edit by themselves (two spaces become a period): off where the app asks for literal text. */
        val smartPunctuation: Boolean = suggestions) {
        fun rechecks(bySwipe: Boolean) = trailing && if (bySwipe) swipeRecheck else automatic != Automatic.NONE
    }

    private fun sensitive(type: Int): Boolean = type and InputType.TYPE_MASK_CLASS != InputType.TYPE_CLASS_TEXT ||
        type and InputType.TYPE_MASK_VARIATION in setOf(
            InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS, InputType.TYPE_TEXT_VARIATION_FILTER,
            InputType.TYPE_TEXT_VARIATION_PERSON_NAME, InputType.TYPE_TEXT_VARIATION_POSTAL_ADDRESS,
        )

    fun needsQuery(type: Int, options: Int): Boolean = !sensitive(type) &&
        options and EditorInfo.IME_MASK_ACTION == EditorInfo.IME_ACTION_SEARCH

    /** Search text is transient; neither it nor an app's explicit private/literal input is learned. */
    fun mayLearn(type: Int, options: Int): Boolean = !sensitive(type) &&
        type and InputType.TYPE_MASK_VARIATION != InputType.TYPE_TEXT_VARIATION_URI &&
        type and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS == 0 &&
        options and EditorInfo.IME_MASK_ACTION != EditorInfo.IME_ACTION_SEARCH &&
        options and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING == 0

    fun decide(type: Int, options: Int, text: String, autocorrect: Boolean,
               allowPartialLast: Boolean = false, trailing: Boolean = true, known: (String) -> Boolean): Decision {
        val hard = sensitive(type)
        val uri = type and InputType.TYPE_MASK_VARIATION == InputType.TYPE_TEXT_VARIATION_URI
        val noSuggestions = type and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS != 0
        // A hint containing "search", URI, or FILTER alone does not authorize an exception.
        val search = options and EditorInfo.IME_MASK_ACTION == EditorInfo.IME_ACTION_SEARCH
        val proseSearch = !hard && search && prose(text, allowPartialLast, known)
        val normal = !hard && !uri && !noSuggestions && !search
        val automatic = when {
            !autocorrect -> Automatic.NONE
            proseSearch -> Automatic.SEMANTIC_SEARCH
            normal -> Automatic.FULL
            else -> Automatic.NONE
        }
        return Decision(
            suggestions = !hard && !uri,
            automatic = automatic,
            learn = mayLearn(type, options),
            swipeRecheck = normal || (proseSearch && autocorrect),
            swipeContext = normal || proseSearch,
            trailing = trailing,
            smartPunctuation = !hard && !uri && !noSuggestions,
        )
    }

    private val word = Regex("[A-Za-z]+(?:['’][A-Za-z]+)?")
    private val grammar = setOf("i", "i'm", "we", "we're", "were", "you", "you're", "your", "they", "they're",
        "their", "there", "he", "she", "it", "it's", "its", "how", "why", "what", "when", "where", "who",
        "whose", "is", "are", "was", "can", "could", "do", "does", "did", "will", "would", "should")

    private fun prose(text: String, allowPartialLast: Boolean, known: (String) -> Boolean): Boolean {
        if (text.length > MAX_QUERY_CHARS) return false
        // Punctuation inside a query, quotes, operators, digits, paths and identifiers stay literal.
        val words = text.trim().trimEnd('?', '!').trimEnd().split(Regex("\\s+"))
        if (words.size < 2 || words.none { it.lowercase() in grammar }) return false
        return words.withIndex().all { (i, w) ->
            word.matches(w) && (w == "I" || w.drop(if (i == 0) 1 else 0).none { it.isUpperCase() }) &&
                (known(w) || (allowPartialLast && words.size >= 3 && i == words.lastIndex && text.lastOrNull()?.isLetter() == true))
        }
    }
}
