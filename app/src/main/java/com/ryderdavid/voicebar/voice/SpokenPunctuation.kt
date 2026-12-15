package com.ryderdavid.voicebar.voice

/**
 * Punctuation said aloud while dictating ("question mark", "period", "comma", "new line"…), handled
 * like [SpokenFormat]'s quotes (voicebar-lhm). [mark] turns each one into a tag such as
 * <question_mark> before the cleanup runs, so the live text shows the mark at once instead of the
 * words. The cleanup keeps a tag where it's punctuation and writes the word where the speaker meant
 * the word ("the Victorian period"). [render] turns the tags into marks, each replacing whatever
 * punctuation the recognizer had put beside it, so the text never gets two. [tidy] is the last check
 * before typing, on every path (a cleanup that kept the words, or the words as heard): "Question mark."
 * left after a sentence becomes the mark, and "Period." after a ? or ! goes.
 *
 * A punctuation word right after "a", "the", "my"… is the word itself ("a question mark over it"),
 * so it isn't tagged; "literal period" types the word.
 */
object SpokenPunctuation {
    enum class Mark(val tag: String, val text: String) {
        QUESTION("question_mark", "?"),
        EXCLAMATION("exclamation_mark", "!"),
        PERIOD("period", "."),
        COMMA("comma", ","),
        COLON("colon", ":"),
        SEMICOLON("semicolon", ";"),
        NEW_LINE("new_line", "\n"),
        NEW_PARAGRAPH("new_paragraph", "\n\n");

        val endsSentence get() = this == QUESTION || this == EXCLAMATION || this == PERIOD
        val breaksLine get() = this == NEW_LINE || this == NEW_PARAGRAPH
    }

    private class Phrase(val words: List<String>, val mark: Mark)

    private val PHRASES: List<Phrase> = buildList {
        fun add(mark: Mark, vararg said: String) = said.forEach { add(Phrase(it.split(' '), mark)) }
        add(Mark.QUESTION, "question mark")
        add(Mark.EXCLAMATION, "exclamation mark", "exclamation point")
        add(Mark.PERIOD, "period", "full stop")
        add(Mark.COMMA, "comma")
        add(Mark.COLON, "colon")
        add(Mark.SEMICOLON, "semicolon", "semi colon")
        add(Mark.NEW_LINE, "new line", "newline")
        add(Mark.NEW_PARAGRAPH, "new paragraph")
    }.sortedByDescending { it.words.size }

    /** Words that make what follows a noun ("the period", "a new line of shoes", "my colon"). */
    private val DETERMINERS = setOf(
        "a", "an", "the", "this", "that", "these", "those", "my", "your", "his", "her", "its", "our", "their",
        "another", "each", "every", "no", "any", "some", "which", "whose", "one",
    )
    /** Words that, right before one, make it the thing itself ("Oxford comma", "trial period"). */
    private val NOUN_BEFORE = setOf(
        "oxford", "serial", "trial", "grace", "waiting", "cooling", "probation", "probationary", "billing", "notice",
        "time", "class", "free", "big", "huge", "giant", "massive", "little", "small", "real",
    )

    private val TAG = Regex("<(" + Mark.entries.joinToString("|") { it.tag } + ")>")
    private val SPACES = Regex("[ \\t]{2,}")
    /** The recognizer's (or a model's) punctuation that a spoken mark replaces. */
    private const val PUNCT = ".,;:!?…"

    private fun core(token: String) = token.lowercase().trim { !it.isLetterOrDigit() && it != '\'' && it != '’' }

    /** [heard] with spoken punctuation as tags. Text that's already tagged passes through. */
    fun mark(heard: String): String {
        val tokens = heard.split(' ').filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return heard
        val out = ArrayList<String>(tokens.size)
        var tagged = false
        var i = 0
        while (i < tokens.size) {
            // "literal period": the word itself
            if (core(tokens[i]) == "literal" && i + 1 < tokens.size) {
                val p = PHRASES.firstOrNull { matches(tokens, i + 1, it) }
                if (p != null) {
                    for (k in p.words.indices) out += tokens[i + 1 + k]
                    i += 1 + p.words.size
                    tagged = true // changed: "literal" goes
                    continue
                }
            }
            val p = PHRASES.firstOrNull { matches(tokens, i, it) }
            if (p == null || meantAsWord(tokens, i, p)) { out += tokens[i]; i++; continue }
            tagged = true
            // the recognizer's punctuation after the phrase ("Question mark.") isn't the speaker's
            out += "<${p.mark.tag}>"
            i += p.words.size
        }
        return if (tagged) out.joinToString(" ") else heard
    }

    private fun matches(tokens: List<String>, at: Int, p: Phrase): Boolean {
        if (at + p.words.size > tokens.size) return false
        for (k in p.words.indices) {
            val t = tokens[at + k]
            if (core(t) != p.words[k]) return false
            // inside a phrase the words run together: "question, mark" isn't one
            if (k < p.words.size - 1 && t.last() in ",.;:!?") return false
        }
        return true
    }

    /** The punctuation word is the word itself here: "a question mark", "the Victorian period", "period of time". */
    private fun meantAsWord(tokens: List<String>, at: Int, p: Phrase): Boolean {
        val before = if (at > 0) tokens[at - 1] else null
        // a sentence ended just before it: it's said as punctuation, whatever came before
        if (before == null || before.last() in ".!?") return false
        val prev = core(before)
        if (prev in DETERMINERS || prev in NOUN_BEFORE) return true
        if (p.mark == Mark.PERIOD) {
            // "the Victorian period", "a trial period"
            if (at > 1 && tokens[at - 2].last() !in ".!?,;:" && core(tokens[at - 2]) in DETERMINERS) return true
            // "a period of time": no pause after it, and "of" follows
            val said = tokens[at + p.words.size - 1]
            val after = tokens.getOrNull(at + p.words.size)
            if (after != null && core(after) == "of" && said.last().isLetter()) return true
        }
        return false
    }

    /** [tagged] with its punctuation tags as marks. Other text (and other tags) are left as they are. */
    fun render(tagged: String): String {
        if (!TAG.containsMatchIn(tagged)) return tagged
        val out = StringBuilder()
        var at = 0
        var capNext = false
        var glue = false
        fun text(s0: String) {
            var s = s0
            if (glue) {
                // after a mark: the recognizer's punctuation and spaces that followed the phrase go
                s = s.trimStart { it == ' ' || it == '\t' || it in PUNCT }
                if (s.isEmpty()) return
                glue = false
                if (out.isNotEmpty() && out.last() != '\n') out.append(' ')
            }
            if (capNext) {
                val i = firstLetter(s)
                if (i >= 0) { s = s.substring(0, i) + s[i].uppercaseChar() + s.substring(i + 1); capNext = false }
            }
            out.append(s)
        }
        for (m in TAG.findAll(tagged)) {
            text(tagged.substring(at, m.range.first))
            val mark = Mark.entries.first { it.tag == m.groupValues[1] }
            place(out, mark)
            capNext = mark.endsSentence || mark.breaksLine
            glue = true
            at = m.range.last + 1
        }
        text(tagged.substring(at))
        return out.toString().replace(SPACES, " ")
    }

    private val ANY_TAG = Regex("</?[a-z_]+>")

    /** Where the first letter of [s] is, outside any tag ("</quote> then" → the t), or -1. */
    private fun firstLetter(s: String): Int {
        var i = 0
        while (i < s.length) {
            if (s[i] == '<') ANY_TAG.matchAt(s, i)?.let { i = it.range.last + 1; continue }
            if (s[i].isLetter()) return i
            i++
        }
        return -1
    }

    private fun place(out: StringBuilder, mark: Mark) {
        while (out.isNotEmpty() && (out.last() == ' ' || out.last() == '\t')) out.setLength(out.length - 1)
        if (mark.breaksLine) {
            // a line break keeps the sentence's own end
            out.append(mark.text)
            return
        }
        val end = out.length - out.reversed().takeWhile { it in PUNCT }.length
        val there = out.substring(end)
        // "Are you coming? Period." means the question mark: a period never replaces ? or !
        if (mark == Mark.PERIOD && there.any { it == '?' || it == '!' }) return
        out.setLength(end)
        while (out.isNotEmpty() && (out.last() == ' ' || out.last() == '\t')) out.setLength(out.length - 1)
        out.append(mark.text)
    }

    private const val NOT_AFTER = "(?<!\\b(?i:a|an|the|this|that|my|your|our|their|another|big|huge|giant|massive|little|small|real) )"
    /** What may follow a leftover: the end, a new line or a new sentence. */
    private const val THEN = "(?=[ \\t]*(?:$|\\n|[A-Z]))"
    /** "Question mark." as a sentence of its own, or as the text's last words. */
    private val LEFT_QUESTION = Regex("([$PUNCT]*)[ \\t]*$NOT_AFTER\\b(?i:(question mark|exclamation (?:mark|point)))\\b[$PUNCT]*$THEN")
    /** "Period." or "Full stop." as a sentence of its own after a question or exclamation. */
    private val LEFT_PERIOD = Regex("([?!])[ \\t]*\\b(?i:period|full stop)\\b\\.*$THEN")

    /**
     * The last check before typing: spoken punctuation left as words where it can only be punctuation
     * ("…at 5? Question mark." or "…at 5 question mark" at the end) becomes the mark.
     */
    fun tidy(text: String): String {
        var s = LEFT_PERIOD.replace(text) { it.groupValues[1] }
        s = LEFT_QUESTION.replace(s) { m ->
            val before = m.groupValues[1]
            val atStart = m.range.first == 0
            // the words alone at the start of the text: nothing to punctuate, leave them
            if (atStart && before.isEmpty()) return@replace m.value
            if (m.groupValues[2].lowercase().startsWith("question")) "?" else "!"
        }
        return s
    }
}
