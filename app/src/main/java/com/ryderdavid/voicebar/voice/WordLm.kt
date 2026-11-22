package com.ryderdavid.voicebar.voice

/**
 * A language model that weighs the words that could come next after some text: what lets
 * autocorrect tell "I'm not finding it" from "Inc not finding or", where every word is a word.
 * Blocking and not thread-safe: use from one worker thread.
 */
interface WordLm {
    /** Shown in the log. */
    val name: String
    val jointScores: Boolean get() = false

    /**
     * How likely each of [candidates] is as the next word after [before] (the text before it, as
     * typed): log-probabilities, so scores after different text can be compared too (how well a
     * word fits before the next one, say). Null when the model couldn't say.
     */
    fun score(before: String, candidates: List<String>): FloatArray?

    /**
     * The words likeliest to come next after [before] (ending with a space, or empty at the start),
     * best first, at most [n], with their log-probabilities; null when the model can't say.
     */
    fun predict(before: String, n: Int): List<Pair<String, Float>>? = null

    fun close()

    companion object {
        /** The words of [text] (letters, apostrophes inside them), the last [n] of them, lowercase. */
        fun lastWords(text: String, n: Int): List<String> {
            val out = ArrayDeque<String>()
            val b = StringBuilder()
            fun end() {
                val w = b.toString().trim('\'')
                if (w.isNotEmpty()) { out.addLast(w.lowercase()); if (out.size > n) out.removeFirst() }
                b.setLength(0)
            }
            for (c in text) when {
                c.isLetter() -> b.append(c)
                (c == '\'' || c == '’') && b.isNotEmpty() -> b.append('\'')
                else -> end()
            }
            end()
            return out.toList()
        }
    }
}
