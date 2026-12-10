package com.ryderdavid.voicebar.voice

import com.ryderdavid.voicebar.tuning.T

import java.io.File
import kotlin.math.ln

/**
 * What the user's own typing says about which word follows which: counts of word pairs and triples,
 * learned on the phone. It sits beside the language model, never in place of it: it gives a bonus to
 * a word that followed these words before, never a penalty (what it hasn't seen proves little), and it
 * answers at once, before the model has loaded. Lowercase words only; sentences start fresh.
 */
class NGram(private val file: File? = null) {
    private val bi = HashMap<String, HashMap<String, Int>>()
    private val tri = HashMap<String, HashMap<String, Int>>()
    private var entries = 0
    private var dirty = 0

    @Synchronized fun learn(prev2: String?, prev1: String?, word: String) {
        val w = word.lowercase()
        if (w.isEmpty() || prev1.isNullOrEmpty()) return
        bump(bi, prev1, w)
        if (!prev2.isNullOrEmpty()) bump(tri, "$prev2 $prev1", w)
        dirty++
        if (entries > MAX_ENTRIES) decay()
    }

    private fun bump(table: HashMap<String, HashMap<String, Int>>, key: String, word: String) {
        val next = table.getOrPut(key) { HashMap() }
        val before = next[word]
        if (before == null) entries++
        next[word] = ((before ?: 0) + 1).coerceAtMost(MAX_COUNT)
    }

    /** The bonus [word] earns after [prev2] [prev1] (0 when never seen there): a log of the counts, triples counting full, pairs half. */
    @Synchronized fun boost(prev2: String?, prev1: String?, word: String): Float {
        if (prev1.isNullOrEmpty()) return 0f
        val w = word.lowercase()
        val t = if (prev2.isNullOrEmpty()) 0 else tri["$prev2 $prev1"]?.get(w) ?: 0
        val b = bi[prev1]?.get(w) ?: 0
        return minOf(MAX_BOOST, ln(1f + t) + HALF * ln(1f + b))
    }

    /** The words likeliest next, best first, with the same pseudo-scores [boost] gives; empty with too little evidence. */
    @Synchronized fun predict(prev2: String?, prev1: String?, n: Int): List<Pair<String, Float>> {
        if (prev1.isNullOrEmpty()) return emptyList()
        val scores = HashMap<String, Float>()
        if (!prev2.isNullOrEmpty()) tri["$prev2 $prev1"]?.forEach { (w, c) -> scores[w] = ln(1f + c) }
        bi[prev1]?.forEach { (w, c) -> scores[w] = (scores[w] ?: 0f) + HALF * ln(1f + c) }
        // one lone pair is a guess, not a habit
        return scores.entries.filter { e -> e.value >= MIN_EVIDENCE }
            .sortedWith(compareByDescending<Map.Entry<String, Float>> { it.value }.thenBy { it.key })
            .take(n).map { it.key to minOf(MAX_BOOST, it.value) }
    }

    /** Halve every count and drop what reaches zero: the oldest habits fade first. */
    @Synchronized private fun decay() {
        for (table in listOf(bi, tri)) {
            val keys = table.keys.toList()
            for (k in keys) {
                val next = table[k] ?: continue
                val it = next.entries.iterator()
                while (it.hasNext()) { val e = it.next(); e.setValue(e.value / 2); if (e.value == 0) { it.remove(); entries-- } }
                if (next.isEmpty()) table.remove(k)
            }
        }
    }

    @Synchronized fun load() {
        val f = file?.takeIf { it.exists() } ?: return
        runCatching {
            f.forEachLine { line ->
                val parts = line.split('\t')
                if (parts.size != 2) return@forEachLine
                val count = parts[1].toIntOrNull() ?: return@forEachLine
                val words = parts[0].split(' ')
                when (words.size) {
                    2 -> put(bi, words[0], words[1], count)
                    3 -> put(tri, "${words[0]} ${words[1]}", words[2], count)
                }
            }
        }
        dirty = 0
    }

    private fun put(table: HashMap<String, HashMap<String, Int>>, key: String, word: String, count: Int) {
        val next = table.getOrPut(key) { HashMap() }
        if (next.put(word, count.coerceIn(1, MAX_COUNT)) == null) entries++
    }

    /** Written only if something was learned since the last time. */
    @Synchronized fun save() {
        val f = file ?: return
        if (dirty == 0) return
        runCatching {
            val tmp = File(f.path + ".tmp")
            tmp.bufferedWriter().use { out ->
                for ((k, next) in bi) for ((w, c) in next) out.append(k).append(' ').append(w).append('\t').append(c.toString()).append('\n')
                for ((k, next) in tri) for ((w, c) in next) out.append(k).append(' ').append(w).append('\t').append(c.toString()).append('\n')
            }
            tmp.renameTo(f)
            dirty = 0
        }
    }

    @Synchronized fun clear() { bi.clear(); tri.clear(); entries = 0; dirty = 1; save(); file?.delete() }

    @Synchronized fun size(): Int = entries

    companion object {
        private const val MAX_ENTRIES = 40_000
        private const val MAX_COUNT = 10_000
        /** The most a bonus can be: a habit nudges the model, it doesn't overrule it. */
        val MAX_BOOST get() = T.contextHabitMaxBoost.v
        private val HALF get() = T.contextHabitPairWeight.v
        /** A suggestion needs at least one pair seen twice, or a triple seen once. */
        private val MIN_EVIDENCE get() = T.contextHabitMinEvidence.v
    }
}

/**
 * [inner] with the user's habits beside it: the same scores plus [NGram]'s bonus for each word that
 * followed these words before, and its words ahead of the model's own in next-word suggestions.
 * [inner] may be null (the model hasn't loaded): then only the habits speak.
 */
class BlendedLm(private val inner: WordLm, private val ngram: NGram) : WordLm {
    override val name get() = inner.name
    override val jointScores get() = inner.jointScores

    override fun score(before: String, candidates: List<String>): FloatArray? {
        val base = inner.score(before, candidates) ?: return null
        val prev = WordLm.lastWords(before.substringAfterLastSentenceEnd(), 2)
        return FloatArray(base.size) { i -> base[i] + bonus(prev, candidates[i]) }
    }

    private fun bonus(prev: List<String>, candidate: String): Float {
        val words = prev + WordLm.lastWords(candidate, 6)
        var total = 0f
        for (k in prev.size until words.size) total += ngram.boost(words.getOrNull(k - 2), words.getOrNull(k - 1), words[k])
        return total
    }

    override fun predict(before: String, n: Int): List<Pair<String, Float>>? {
        val own = personal(before, n)
        val model = inner.predict(before, n)
        if (own.isEmpty()) return model
        val top = model?.firstOrNull()?.second ?: 0f
        val merged = own.map { it.first to top + it.second } + (model ?: emptyList()).filter { m -> own.none { it.first.equals(m.first, true) } }
        return merged.take(maxOf(n, own.size))
    }

    private fun personal(before: String, n: Int): List<Pair<String, Float>> {
        val prev = WordLm.lastWords(before.substringAfterLastSentenceEnd(), 2)
        return ngram.predict(prev.getOrNull(prev.size - 2), prev.lastOrNull(), n)
    }

    override fun close() = inner.close()
}

/** The text after the last sentence end: habits don't carry across one. */
internal fun String.substringAfterLastSentenceEnd(): String {
    val i = indexOfLast { it == '.' || it == '!' || it == '?' || it == '\n' }
    return if (i < 0) this else substring(i + 1)
}
