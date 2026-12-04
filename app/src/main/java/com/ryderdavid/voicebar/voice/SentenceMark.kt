package com.ryderdavid.voicebar.voice

/**
 * The smart period (voicebar-67q): a swipe that ends on the period key ends its sentence, with a
 * period or a question mark chosen here, at once and on the phone. These are rules, not a model:
 * the typing check that runs after the sentence may still swap the mark, and ⋮ or the period tapped again cycles it.
 *
 * A question starts with a question word ("what", "how about") or with a helping verb and its
 * subject ("can you", "is it", "don't they"), possibly after a greeting or a name ("hey Sam, are
 * you…"), or ends in a tag (", right", ", isn't it", "or not"). "What a day", "how nice", "do it",
 * "have a good one" and "when you're home, call me" are not questions.
 */
object SentenceMark {
    /** What a repeat tap on the period (and ⋮ after a smart mark) goes round. */
    const val CYCLE = ".!?"

    /** The sentence the cursor is in: [before] since the last sentence end (or line break). */
    fun sentence(before: String): String {
        var start = 0
        for (i in before.indices) if (before[i] == '\n' || before[i] in ".!?" && (i + 1 < before.length && before[i + 1].isWhitespace())) start = i + 1
        return before.substring(start).trim()
    }

    /** '?' when [sentence] reads as a question, else '.'. */
    fun choose(sentence: String): Char = if (isQuestion(sentence)) '?' else '.'

    fun isQuestion(sentence: String): Boolean {
        val text = sentence.trim().trimEnd('.', '!', '?', ',', ';', ':').trim()
        if (text.isEmpty()) return false
        val clauses = text.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (clauses.isEmpty()) return false
        // a tag at the end: ", right", ", isn't it", "or not"
        if (clauses.size > 1 && isTag(words(clauses.last()))) return true
        val all = words(text)
        if (all.size >= 2 && all.takeLast(2).let { it[0] == "or" && it[1] in TAIL_OR }) return true
        // the opening clause; a word or two before a comma ("hey Sam, are you…", "last night, did you…") is skipped
        var at = 0
        while (at < clauses.size - 1 && words(clauses[at]).let { w -> w.size <= 2 && w.firstOrNull() !in WH && w.firstOrNull() !in AUX }) at++
        val opening = clauses[at]
        val w = words(opening).dropWhile { it in FILLERS }
        if (w.isEmpty()) return false
        val first = w[0]
        val second = w.getOrNull(1)
        if (first in WH) {
            if (first == "what" && second in setOf("a", "an")) return false
            if (first == "how" && second in EXCLAIMED) return false
            // "when you're home, call me": the question word starts a clause, and the sentence is what follows
            if (first in SUBORDINATE && at < clauses.size - 1) return clauses.drop(at + 1).joinToString(", ").let { isQuestion(it) }
            return true
        }
        if (first in AUX) {
            if (second == null) return false
            if (first == "have" && second in setOf("a", "an", "fun")) return false
            // "do it", "do the dishes", "don't touch that": an instruction ("do you", "does it" ask)
            if (first in setOf("do", "don't") && (second in DETERMINERS || second == "it")) return false
            return second in SUBJECTS || isName(opening, second)
        }
        if (first in ASKING) return true
        if (first == "want" && second in setOf("to", "me", "some", "a", "any")) return true
        return false
    }

    private fun isTag(w: List<String>): Boolean = when (w.size) {
        1 -> w[0] in TAGS
        2 -> w[0] in AUX && w[0].endsWith("n't") && w[1] in SUBJECTS || w.joinToString(" ") in setOf("or not", "or what", "you think", "you know")
        else -> false
    }

    /** Lowercase words, apostrophes kept ("don't"). */
    private fun words(s: String): List<String> =
        Regex("[A-Za-z]+(?:['’][A-Za-z]+)*").findAll(s).map { it.value.lowercase().replace('’', '\'') }.toList()

    /** Whether [word] is written with a capital in [clause] past its first word: a name ("is Sam coming"). */
    private fun isName(clause: String, word: String): Boolean {
        val m = Regex("[A-Za-z]+").findAll(clause).map { it.value }.toList()
        val idx = m.indexOfFirst { it.equals(word, ignoreCase = true) }
        return idx > 0 && word != "i" && m[idx][0].isUpperCase()
    }

    private val WH = setOf("who", "whom", "whose", "what", "when", "where", "why", "how", "which", "whats", "what's", "where's", "who's", "how's", "when's", "why's")
    private val SUBORDINATE = setOf("when", "where", "how", "whenever", "wherever")
    private val EXCLAIMED = setOf("nice", "cool", "great", "sweet", "kind", "awesome", "lovely", "funny", "weird", "sad", "wonderful",
        "beautiful", "amazing", "cute", "lucky", "rude", "strange", "annoying", "exciting", "interesting", "fun", "perfect", "embarrassing")
    private val AUX = setOf("is", "are", "am", "was", "were", "do", "does", "did", "can", "could", "will", "would", "should", "shall",
        "may", "might", "must", "have", "has", "had", "isn't", "aren't", "wasn't", "weren't", "don't", "doesn't", "didn't", "can't",
        "couldn't", "won't", "wouldn't", "shouldn't", "haven't", "hasn't", "hadn't", "mustn't", "shan't", "ain't")
    private val SUBJECTS = setOf("i", "you", "we", "they", "he", "she", "it", "this", "that", "these", "those", "there", "anyone",
        "anybody", "someone", "somebody", "everyone", "everybody", "anything", "something", "everything", "nothing", "y'all", "u", "ya",
        "your", "my", "our", "their", "his", "her", "its", "the", "a", "an", "any", "some", "mom", "dad", "ur")
    private val DETERMINERS = setOf("the", "a", "an", "your", "my", "this", "that", "these", "those", "some", "our", "his", "her", "their")
    private val FILLERS = setOf("so", "and", "but", "ok", "okay", "hey", "hi", "hello", "well", "oh", "um", "uh", "also", "then",
        "anyway", "yo", "wait", "sorry", "now", "btw", "also", "plus", "or", "honestly", "seriously", "babe", "dude", "man")
    /** Openings that ask without a question word: "anyone free tonight", "any idea". */
    private val ASKING = setOf("anyone", "anybody", "any", "wanna", "thoughts", "whatcha", "howdy's")
    private val TAGS = setOf("right", "ok", "okay", "yeah", "yes", "no", "huh", "eh", "correct", "true", "yea", "agreed", "deal")
    private val TAIL_OR = setOf("not", "what", "no", "nah")
}
