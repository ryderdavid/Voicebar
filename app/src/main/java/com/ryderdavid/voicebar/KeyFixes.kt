package com.ryderdavid.voicebar

/**
 * The fixes Voicebar's keyboard makes when a word is finished with a space: "i" to "I", and the
 * contractions people type without their apostrophe ("dont", "im"). Only words that aren't words
 * on their own ("ill", "wont", "lets", "were" are, so they're left alone). ⌫ right after undoes it.
 */
object KeyFixes {
    private val FIXES = mapOf(
        "i" to "I", "im" to "I'm", "ive" to "I've", "id" to "I'd",
        "dont" to "don't", "cant" to "can't", "doesnt" to "doesn't", "didnt" to "didn't", "isnt" to "isn't",
        "arent" to "aren't", "wasnt" to "wasn't", "werent" to "weren't", "havent" to "haven't", "hasnt" to "hasn't",
        "hadnt" to "hadn't", "wouldnt" to "wouldn't", "couldnt" to "couldn't", "shouldnt" to "shouldn't",
        "thats" to "that's", "whats" to "what's", "theres" to "there's", "heres" to "here's", "whos" to "who's",
        "youre" to "you're", "theyre" to "they're", "youve" to "you've", "theyve" to "they've", "weve" to "we've",
        "youll" to "you'll", "theyll" to "they'll", "itll" to "it'll", "thatll" to "that'll", "youd" to "you'd",
        "theyd" to "they'd", "shes" to "she's", "hes" to "he's", "didn" to "didn't", "wouldve" to "would've",
        "couldve" to "could've", "shouldve" to "should've", "aint" to "ain't", "yall" to "y'all", "whatll" to "what'll", "shant" to "shan't",
        // typed with the apostrophe, still the capital I
        "i'm" to "I'm", "i'll" to "I'll", "i've" to "I've", "i'd" to "I'd",
    )

    /** Before "ill", the words that make it the adjective ("was ill", "feel ill"); anywhere else it's "I'll". */
    private val ILL_ADJECTIVE = setOf(
        "is", "was", "am", "are", "were", "be", "been", "being", "feel", "feels", "felt", "feeling", "look", "looks", "looked",
        "looking", "seem", "seems", "seemed", "become", "became", "becomes", "get", "gets", "got", "getting", "fall", "falls",
        "fell", "falling", "very", "too", "really", "quite", "pretty", "mentally", "critically", "terminally", "seriously",
        "gravely", "chronically", "an", "the", "of", "no", "not", "more", "most", "less", "bit", "kinda", "sorta", "slightly",
        "little", "extremely", "incredibly", "super", "sick", "as", "with", "their", "his", "her", "my", "your", "our",
    )
    /** After these (or at a sentence's start), "its" is "it's": "I think it's fine", "because it's late". */
    private val ITS_CLAUSE = setOf(
        "think", "thought", "guess", "hope", "know", "knew", "sure", "because", "cause", "cuz", "cos", "coz", "if", "when", "since",
        "maybe", "yeah", "yes", "no", "ok", "okay", "oh", "so", "but", "now", "then", "that", "said", "says", "like", "unless",
        "until", "while", "where", "how", "why", "what", "whether", "though", "although", "honestly", "actually", "basically",
        "literally", "probably", "definitely", "hey", "well", "lol", "haha", "omg", "wow", "yep", "nope", "sorry", "thanks", "way",
        "believe", "feel", "feels", "felt", "seems", "means", "mean", "say", "tell", "told", "bet", "suppose", "realize", "realized",
    )
    /** After these (or at a sentence's start), "lets" is "let's": "so let's go". */
    private val LETS_START = setOf(
        "so", "ok", "okay", "now", "then", "yeah", "yes", "well", "alright", "right", "come", "oh", "and", "but", "guys", "hey",
        "please", "sure", "fine", "cool", "great", "instead", "maybe", "first", "next", "today", "tomorrow", "tonight",
    )

    /**
     * Words that are ordinary words too, but where the word before shows the contraction was meant:
     * "ill be there" as "I'll be there", "I think its fine" as "it's", "lets go" at a sentence's start
     * as "let's". [before] is the text up to the word. Null when the word before doesn't settle it.
     */
    fun inContext(word: String, before: String): String? {
        val w = word.lowercase()
        if (w != "ill" && w != "its" && w != "lets") return null
        val head = before.trimEnd()
        val start = head.isEmpty() || head.last() in ".!?\n:;\"(" || head.endsWith("...")
        val previous = Regex("[\\p{L}']+$").find(head)?.value?.lowercase()
        val fixed = when (w) {
            "ill" -> if (start || previous == null || previous !in ILL_ADJECTIVE) "I'll" else null
            "its" -> if (start || previous in ITS_CLAUSE) "it's" else null
            else -> if (start || previous in LETS_START) "let's" else null
        } ?: return null
        val out = when {
            word.length > 1 && word.all { it.isUpperCase() } -> fixed.uppercase()
            word[0].isUpperCase() -> fixed.replaceFirstChar { it.uppercaseChar() }
            else -> fixed
        }
        return out.takeIf { it != word }
    }

    /** [word] fixed, in the case it was typed in; null when it's fine as it is. */
    fun fix(word: String): String? {
        if (word.isEmpty()) return null
        val curly = '\u2019' in word
        val f = FIXES[word.lowercase().replace('\u2019', '\'')]?.let { if (curly) it.replace('\'', '\u2019') else it } ?: return null
        val out = when {
            word.length > 1 && word.all { it.isUpperCase() } -> f.uppercase()
            word[0].isUpperCase() -> f.replaceFirstChar { it.uppercaseChar() }
            else -> f
        }
        return out.takeIf { it != word }
    }
}
