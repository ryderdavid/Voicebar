package com.ryderdavid.voicebar.extensions

import android.text.InputType

/** The kinds of text box an extension's suggestion can be for. Passwords are never any of them. */
enum class FieldKind {
    EMAIL, USERNAME, TEXT, ANY,
    // voicebar-3629: contact boxes
    NAME, GIVEN_NAME, FAMILY_NAME, PHONE, STREET, CITY, REGION, POSTAL_CODE, COUNTRY;

    companion object {
        val NAMES = entries.map { it.name.lowercase() }
        fun named(s: String) = entries.firstOrNull { it.name.equals(s.trim(), ignoreCase = true) }

        private val PASSWORDS = setOf(InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)
        private val EMAILS = setOf(InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS)
        private fun words(s: String) = Regex(s, RegexOption.IGNORE_CASE)
        private val EMAIL_WORDS = words("""e-?mail""")
        private val USER_WORDS = words("""user|login|log in|sign in|sign-in|account""")
        private val PASSWORD_WORDS = words("""passw|passcode|\bpin\b""")
        // apps' field names run words together (first_name, firstName, given-name), so _ - and case changes count as breaks
        private val GIVEN_WORDS = words("""first.?name|given.?name|forename|\bfname\b|\bfirst\b""")
        private val FAMILY_WORDS = words("""last.?name|family.?name|surname|\blname\b|\blast\b""")
        private val NAME_WORDS = words("""\bname\b|full.?name|your.?name|_name\b|^name""")
        private val NOT_PERSON_NAME = words("""user.?name|nick.?name|display.?name|company|business|organi[sz]ation|card.?holder|file|account.?name|screen.?name|\bpet\b""")
        private val PHONE_WORDS = words("""phone|mobile|\btel\b|telephone|\bcell\b""")
        private val STREET_WORDS = words("""street|address.?line|\baddr|^address|\baddress\b""")
        private val CITY_WORDS = words("""\bcity\b|\btown\b|locality|suburb""")
        private val REGION_WORDS = words("""\bstate\b|province|\bregion\b|county""")
        private val POSTAL_WORDS = words("""\bzip|postal|post.?code|postcode""")
        private val COUNTRY_WORDS = words("""country""")

        /**
         * What a box is, from its input type and the words apps put on it (hint, field name). Empty
         * for passwords and anything that isn't text (a phone box is [PHONE], a number box only when
         * its words say it's a postal code); [ANY] is in every other result, [TEXT] when nothing more
         * is known.
         */
        fun of(inputType: Int, hint: String?, fieldName: String?): Set<FieldKind> {
            val words = listOfNotNull(hint, fieldName).joinToString(" ")
            if (PASSWORD_WORDS.containsMatchIn(words)) return emptySet()
            when (inputType and InputType.TYPE_MASK_CLASS) {
                InputType.TYPE_CLASS_PHONE -> return setOf(ANY, PHONE)
                InputType.TYPE_CLASS_NUMBER -> return if (POSTAL_WORDS.containsMatchIn(words)) setOf(ANY, POSTAL_CODE) else emptySet()
                InputType.TYPE_CLASS_TEXT -> Unit
                else -> return emptySet()
            }
            val variation = inputType and InputType.TYPE_MASK_VARIATION
            if (variation in PASSWORDS) return emptySet()
            val kinds = mutableSetOf(ANY)
            val email = variation in EMAILS || EMAIL_WORDS.containsMatchIn(words)
            if (email) kinds += EMAIL
            if (USER_WORDS.containsMatchIn(words)) kinds += USERNAME
            if (!email) {
                val person = variation == InputType.TYPE_TEXT_VARIATION_PERSON_NAME
                val notPerson = NOT_PERSON_NAME.containsMatchIn(words)
                if (!notPerson && (person || NAME_WORDS.containsMatchIn(words) || GIVEN_WORDS.containsMatchIn(words) || FAMILY_WORDS.containsMatchIn(words))) {
                    kinds += when {
                        GIVEN_WORDS.containsMatchIn(words) -> GIVEN_NAME
                        FAMILY_WORDS.containsMatchIn(words) -> FAMILY_NAME
                        else -> NAME
                    }
                }
                if (PHONE_WORDS.containsMatchIn(words)) kinds += PHONE
                // the parts of an address before the whole of it: "City" isn't the street
                when {
                    POSTAL_WORDS.containsMatchIn(words) -> kinds += POSTAL_CODE
                    CITY_WORDS.containsMatchIn(words) -> kinds += CITY
                    REGION_WORDS.containsMatchIn(words) -> kinds += REGION
                    COUNTRY_WORDS.containsMatchIn(words) -> kinds += COUNTRY
                    variation == InputType.TYPE_TEXT_VARIATION_POSTAL_ADDRESS || STREET_WORDS.containsMatchIn(words) -> kinds += STREET
                }
            }
            if (kinds.size == 1) kinds += TEXT
            return kinds
        }
    }
}
