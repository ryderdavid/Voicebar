package com.ryderdavid.voicebar.voice

/** Grammatical likelihood is not permission to turn a question into a statement or drop its subject. */
object SentenceIntent {
    private val words = Regex("[A-Za-z]+(?:['’][A-Za-z]+)?")
    private val leading = setOf("and", "but", "so", "also", "then")
    private val questions = setOf("what", "who", "when", "where", "why", "how", "which", "whose",
        "is", "are", "am", "was", "were", "do", "does", "did", "have", "has", "had", "can", "could", "will", "would", "shall", "should", "may", "might", "must")
    private val pronouns = setOf("i", "you", "he", "she", "it", "we", "they")
    private val questionSubjects = pronouns + setOf("the", "a", "an", "this", "that", "these", "those", "there", "anyone", "anybody", "someone", "everyone", "your", "our", "their", "my")
    private fun tokens(text: String) = words.findAll(text).map { it.value.lowercase().replace('’', '\'') }.toList()
    private fun question(text: String): Pair<Boolean, String?> {
        val w = tokens(text.substringAfterLast(':')).dropWhile { it in leading }
        val root = w.firstOrNull()?.substringBefore('\'')
        val yes = root in questions && (root in setOf("what", "who", "when", "where", "why", "how", "which", "whose") || w.getOrNull(1) in questionSubjects)
        return yes to if (yes) w.drop(1).take(3).firstOrNull { it in pronouns } else null
    }
    fun preserves(before: String, after: String): Boolean {
        val old = before.split(Regex("[.!?;\\n]"))
        val new = after.split(Regex("[.!?;\\n]"))
        if (old.size != new.size) return false
        for ((a, b) in old.zip(new)) {
            val (wasQuestion, subject) = question(a)
            val (isQuestion, nextSubject) = question(b)
            if (wasQuestion && (!isQuestion || subject != null && nextSubject != subject)) return false
            val oldTokens = tokens(a)
            // Preserve explicit pronouns in order, including contractions. A lone-letter fragment
            // after a pronoun may instead be an accidentally split word (I s / I m).
            val previousPronouns = oldTokens.filterIndexed { i, word ->
                word.substringBefore('\'') in pronouns && oldTokens.getOrNull(i + 1)?.length != 1
            }.map { it.substringBefore('\'') }
            val nextPronouns = tokens(b).map { it.substringBefore('\'') }.filter { it in pronouns }
            var at = 0
            for (word in nextPronouns) if (previousPronouns.getOrNull(at) == word) at++
            if (at != previousPronouns.size) return false
        }
        fun negations(text: String) = tokens(text).map { it.replace("'", "") }
            .filter { it in setOf("not", "never", "no", "without", "cant", "dont", "wont", "isnt", "arent", "wasnt", "werent", "shouldnt", "couldnt", "wouldnt", "didnt", "doesnt", "havent", "hasnt", "hadnt") }
        return negations(before) == negations(after)
    }
}
