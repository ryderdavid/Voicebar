package com.ryderdavid.voicebar

import android.text.InputType
import android.view.inputmethod.EditorInfo

/** Field hints govern presentation; a narrowly recognized prose search may still be corrected. */
object TypingPolicy {
    const val MAX_QUERY_CHARS = 256
    enum class Automatic { NONE, FULL, SEMANTIC_SEARCH }
    data class Decision(val suggestions: Boolean, val automatic: Automatic, val learn: Boolean,
                        val swipeRecheck: Boolean, val swipeContext: Boolean,
                        /** Words may still change after you've moved past them (off: "Correct only as you type"). */
                        val trailing: Boolean = true) {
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
            suggestions = !hard && !uri && !noSuggestions,
            automatic = automatic,
            learn = mayLearn(type, options),
            swipeRecheck = normal || (proseSearch && autocorrect),
            swipeContext = normal || proseSearch,
            trailing = trailing,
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
