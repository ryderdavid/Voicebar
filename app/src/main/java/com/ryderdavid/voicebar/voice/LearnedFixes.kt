package com.ryderdavid.voicebar.voice

import com.ryderdavid.voicebar.tuning.T

import org.json.JSONArray
import org.json.JSONObject

/**
 * Corrections you make to the keyboard's own words, learned once you've made the same one twice.
 * A word the keyboard put in (a swipe, an autocorrect, a word changed for the next one) is
 * remembered with the text before it ([made]). When a word you finish lands in the same place
 * (the same text before it) and differs, you replaced it ([finished]): by typing over it, picking
 * another suggestion, or swiping again. The second time the same replacement happens, it's offered
 * ("Always words?"); accepted, the keyboard puts in your word wherever it would have put its own.
 * Kept pure so it can be tested; the service saves it.
 */
class LearnedFixes {
    data class Offer(val from: String, val to: String)

    private class Made(val word: String, val tail: String, val at: Long)

    private val made = ArrayDeque<Made>()
    private val counts = HashMap<String, Int>()
    private val learned = HashMap<String, String>()
    private val declined = HashSet<String>()
    /** Words changed for the next one and put back with ⌫: never changed that way again. */
    private val refused = HashSet<String>()
    /** A semantic undo rejects that phrase, not the same word substitution in every sentence. */
    private val refusedContexts = LinkedHashSet<String>()
    private fun contextKey(context: String, replacement: String): String =
        java.security.MessageDigest.getInstance("SHA-256").digest((context + "\u0000" + norm(replacement)).toByteArray())
            .joinToString("") { "%02x".format(it) }
    @Synchronized fun refuseContext(context: String, replacement: String) {
        refusedContexts += contextKey(context, replacement)
        while (refusedContexts.size > 256) refusedContexts.remove(refusedContexts.first())
    }
    @Synchronized fun refusedContext(context: String, replacement: String) = contextKey(context, replacement) in refusedContexts

    private fun key(from: String, to: String) = norm(from) + "\u0000" + norm(to)
    private fun norm(w: String) = w.lowercase().replace('’', '\'')

    /** The keyboard put [word] in after [tail] (the text right before it). */
    @Synchronized fun made(word: String, tail: String, now: Long) {
        made.removeAll { it.tail == tail(tail) || now - it.at > WINDOW_MS }
        made.addLast(Made(word, tail(tail), now))
        while (made.size > KEEP) made.removeFirst()
    }

    /** What the keyboard put in after [tail] was taken back (⌫ right after): nothing to learn from it. */
    @Synchronized fun forget(tail: String) { made.removeAll { it.tail == tail(tail) } }

    /**
     * You finished [word] after [tail]: when it replaced the keyboard's word there, that counts, and
     * the second time the same replacement is made, it's offered.
     */
    @Synchronized fun finished(word: String, tail: String, now: Long): Offer? {
        val m = made.lastOrNull { it.tail == tail(tail) && now - it.at <= WINDOW_MS } ?: return null
        made.remove(m)
        if (norm(m.word) == norm(word) || word.length < 2 || word.any { !it.isLetter() && it != '\'' && it != '’' }) return null
        val k = key(m.word, word)
        if (k in declined || learned[norm(m.word)] == norm(word)) return null
        val n = (counts[k] ?: 0) + 1
        counts[k] = n
        return if (n >= TIMES) Offer(m.word, word) else null
    }

    @Synchronized fun accept(o: Offer) { learned[norm(o.from)] = norm(o.to); counts.remove(key(o.from, o.to)) }

    @Synchronized fun decline(o: Offer) { declined += key(o.from, o.to); counts.remove(key(o.from, o.to)) }

    /** What you've taught the keyboard to put in instead of [word] (in its case), or null. */
    @Synchronized fun instead(word: String): String? = learned[norm(word)]?.let { WordSuggester.caseLike(word, it) }

    /** A word changed for the next one ([from] to [to]) was put back. */
    @Synchronized fun refuse(from: String, to: String) { refused += key(from, to) }

    @Synchronized fun refused(from: String, to: String) = key(from, to) in refused

    /** What you've taught it, from its word to yours. */
    @Synchronized fun all(): Map<String, String> = learned.toSortedMap()

    @Synchronized fun remove(from: String) { learned.remove(norm(from)) }

    @Synchronized fun save(): String = JSONObject()
        .put("learned", JSONObject(learned as Map<*, *>))
        .put("counts", JSONObject(counts as Map<*, *>))
        .put("declined", JSONArray(declined.sorted()))
        .put("refused", JSONArray(refused.sorted()))
        .put("refusedContexts", JSONArray(refusedContexts.toList()))
        .toString()

    @Synchronized fun load(json: String?) {
        learned.clear(); counts.clear(); declined.clear(); refused.clear(); refusedContexts.clear()
        runCatching {
            val o = JSONObject(json ?: return)
            o.optJSONObject("learned")?.let { l -> for (k in l.keys()) learned[k] = l.getString(k) }
            o.optJSONObject("counts")?.let { c -> for (k in c.keys()) counts[k] = c.getInt(k) }
            o.optJSONArray("declined")?.let { a -> for (i in 0 until a.length()) declined += a.getString(i) }
            o.optJSONArray("refused")?.let { a -> for (i in 0 until a.length()) refused += a.getString(i) }
            o.optJSONArray("refusedContexts")?.let { a -> for (i in maxOf(0, a.length() - 256) until a.length()) refusedContexts += a.getString(i) }
        }
    }

    companion object {
        /** The same replacement this many times is offered. */
        val TIMES get() = T.contextLearnedTimes.v
        /** A word the keyboard put in is watched this long for being replaced. */
        const val WINDOW_MS = 5 * 60_000L
        /** And at most this many at once. */
        const val KEEP = 6
        /** How much of the text before a word places it. */
        const val TAIL = 32

        fun tail(text: String) = text.takeLast(TAIL)
    }
}
