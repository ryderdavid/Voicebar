package com.ryderdavid.voicebar.voice

/**
 * Joins a dictation's stretches (each pause commits one, voicebar-495c.8) into one text, without
 * the marks the recognizer leaves at a pause (voicebar-495c.12). A stretch that stopped mid-thought
 * comes back as "Combine both the..." and the next as "No project chat": the ellipsis goes, and the
 * next word loses the capital the recognizer gave it for starting a stretch, unless the text before
 * ended a sentence, or the word is "I" or a name ([keepsCapital]).
 */
object PauseJoin {
    /** Three or more dots, or "…", with the spaces around them. */
    private val ELLIPSIS = Regex("""\s*(?:\.{3,}|…)+\s*""")
    /** A word written with only its first letter capital: "No", "Tab". Not "I", "I'm", "API" or "iPhone". */
    private val PLAIN_CAPITAL = Regex("""^([A-Z])([a-z]+(?:'[a-z]+)?)(?![A-Za-z])""")
    private const val SENTENCE_END = ".?!:"

    fun join(parts: List<String>, keepsCapital: (String) -> Boolean = { false }): String {
        val out = StringBuilder()
        for (part in parts) for (piece in part.split(ELLIPSIS)) {
            val p = piece.trim()
            if (p.isEmpty()) continue
            if (out.isEmpty()) { out.append(p); continue }
            val next = if (out.last() in SENTENCE_END) p else lowerFirst(p, keepsCapital)
            out.append(' ').append(next)
        }
        return out.toString()
    }

    private fun lowerFirst(p: String, keepsCapital: (String) -> Boolean): String {
        val m = PLAIN_CAPITAL.find(p) ?: return p
        if (keepsCapital(m.value)) return p
        return p.replaceFirstChar { it.lowercaseChar() }
    }
}
