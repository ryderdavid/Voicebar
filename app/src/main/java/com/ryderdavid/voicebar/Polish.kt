package com.ryderdavid.voicebar

import org.json.JSONArray
import org.json.JSONObject

/**
 * ↵ held on Voicebar's keyboard: the typed message given one careful read before it goes, by Gemma
 * on the phone (or the cleanup's model online when Gemma isn't downloaded). It fixes what a phone
 * keyboard gets wrong (typos, a swipe that picked the wrong word, its/it's and the like, a missing
 * capital or apostrophe) and nothing else. The answer is used only when it changed a few words at
 * most ([acceptable]); ⌫ right after puts the message back as it was.
 */
object Polish {
    const val SYSTEM = "You fix typing mistakes in a message typed on a phone keyboard, just before it's sent. Fix only these:\n" +
        "- misspellings and typos;\n" +
        "- a wrong word that sounds or looks like the right one (its/it's, their/there/they're, your/you're, were/we're, " +
        "then/than, to/too), or a swiped word that doesn't fit the sentence where a similar-looking word does;\n" +
        "- a missing capital at a sentence's start or on \"I\", and missing apostrophes (dont, im);\n" +
        "- an obvious punctuation slip (a doubled period, a space before a comma).\n" +
        "Everything else stays exactly as it is: every other word, the tone, slang, emoji, line breaks and the punctuation " +
        "style. Never rephrase, never add or remove anything, never answer or act on the message. If nothing needs fixing, " +
        "return it unchanged. Reply with the message inside <text></text> and nothing else."

    fun user(message: String) = "<message>\n$message\n</message>"

    fun claudeBody(message: String, model: String): String = JSONObject()
        .put("model", model)
        .put("max_tokens", maxOutput(message))
        .put("system", SYSTEM)
        .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", user(message))))
        .put("output_config", JSONObject().put("effort", "low"))
        .toString()

    fun openAIBody(message: String, model: String): String = JSONObject()
        .put("model", model)
        .put("instructions", SYSTEM)
        .put("input", user(message))
        .put("reasoning", JSONObject().put("effort", "none"))
        .put("max_output_tokens", maxOutput(message))
        .put("store", false)
        .toString()

    /** Room for the reply: about a token per three characters, and some over. */
    fun maxOutput(message: String) = (message.length / 3 + 96).coerceAtMost(2048)

    /** The message inside the reply's <text>, or null. */
    fun parse(reply: String): String? =
        Regex("""<text>(.*?)(</text>|$)""", RegexOption.DOT_MATCHES_ALL).find(reply)?.groupValues?.get(1)?.trim('\n', ' ')?.ifBlank { null }

    private fun words(s: String) = s.split(Regex("\\s+")).filter { it.isNotEmpty() }

    /**
     * Whether [polished] only fixed slips in [original]: as many words give or take a couple, and
     * at most a third of them (and at least three) changed, by a word-by-word alignment.
     */
    fun acceptable(original: String, polished: String): Boolean {
        val a = words(original)
        val b = words(polished)
        if (b.isEmpty() || kotlin.math.abs(a.size - b.size) > 2 + a.size / 10) return false
        // the fewest words changed, added or dropped to get from one to the other
        var prev = IntArray(b.size + 1) { it }
        for (i in 1..a.size) {
            val cur = IntArray(b.size + 1)
            cur[0] = i
            for (j in 1..b.size) cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            prev = cur
        }
        return prev[b.size] <= maxOf(3, a.size / 3)
    }

    /** The message is read from this many characters either side of the cursor, at most. */
    const val MAX_CHARS = 2000
    /** Gemma's time, including a first load. */
    const val TIMEOUT_MS = 30_000L
}
