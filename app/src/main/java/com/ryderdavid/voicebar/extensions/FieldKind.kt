package com.ryderdavid.voicebar.extensions

import android.text.InputType

/** The kinds of text box an extension's suggestion can be for. Passwords are never any of them. */
enum class FieldKind {
    EMAIL, USERNAME, TEXT, ANY;

    companion object {
        val NAMES = entries.map { it.name.lowercase() }
        fun named(s: String) = entries.firstOrNull { it.name.equals(s.trim(), ignoreCase = true) }

        private val PASSWORDS = setOf(InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)
        private val EMAILS = setOf(InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS)
        private val EMAIL_WORDS = Regex("""e-?mail""", RegexOption.IGNORE_CASE)
        private val USER_WORDS = Regex("""user|login|log in|sign in|sign-in|account""", RegexOption.IGNORE_CASE)
        private val PASSWORD_WORDS = Regex("""passw|passcode|\bpin\b""", RegexOption.IGNORE_CASE)

        /**
         * What a box is, from its input type and the words apps put on it (hint, field name). Empty
         * for passwords and anything that isn't text; [ANY] is in every other result.
         */
        fun of(inputType: Int, hint: String?, fieldName: String?): Set<FieldKind> {
            if (inputType and InputType.TYPE_MASK_CLASS != InputType.TYPE_CLASS_TEXT) return emptySet()
            val variation = inputType and InputType.TYPE_MASK_VARIATION
            if (variation in PASSWORDS) return emptySet()
            val words = listOfNotNull(hint, fieldName).joinToString(" ")
            if (PASSWORD_WORDS.containsMatchIn(words)) return emptySet()
            val kinds = mutableSetOf(ANY)
            if (variation in EMAILS || EMAIL_WORDS.containsMatchIn(words)) kinds += EMAIL
            if (USER_WORDS.containsMatchIn(words)) kinds += USERNAME
            if (kinds.size == 1) kinds += TEXT
            return kinds
        }
    }
}
