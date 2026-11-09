package com.ryderdavid.voicebar.voice

import android.content.Context
import org.pytorch.executorch.EValue
import org.pytorch.executorch.Module
import org.pytorch.executorch.Tensor
import java.io.File

/**
 * FUTO Swipe's English context model (chosen_planarian, under the FUTO Model Weights License 1.0):
 * 1.5M parameters reading up to the last 16 words and giving a vector that scores any next word,
 * by a dot product with that word's embedding plus its bias. The 32,768 words of its vocabulary
 * (assets/swipe/context_vocab.txt) have embeddings of their own; any other word shares two of the
 * model's hash buckets, picked by [Vocab.buckets].
 */
class FutoContextLm private constructor(private val module: Module, private val vocab: Vocab, private val out: Embeddings) : WordLm {
    override val name = "FUTO context"

    /** The output side: each vocabulary word's embedding and bias, and each hash bucket's. */
    class Embeddings(val dim: Int, val exact: FloatArray, val exactBias: FloatArray, val hashed: FloatArray, val hashedBias: FloatArray) {
        val numExact get() = exactBias.size
        val numBuckets get() = hashedBias.size

        /** Every vocabulary word's score after the context that gave [h], by its id less 1. */
        fun scoreAll(h: FloatArray): FloatArray = FloatArray(numExact) { id ->
            var s = exactBias[id]
            val o = id * dim
            for (d in 0 until dim) s += h[d] * exact[o + d]
            s
        }

        /** The log of the sum of e to every vocabulary word's score: what makes them log-probabilities. */
        fun logSum(h: FloatArray, all: FloatArray = scoreAll(h)): Float {
            var m = Float.NEGATIVE_INFINITY
            for (v in all) if (v > m) m = v
            var sum = 0.0
            for (v in all) sum += kotlin.math.exp((v - m).toDouble())
            return m + kotlin.math.ln(sum).toFloat()
        }

        /** [word]'s score after the context that gave [h]. */
        fun score(h: FloatArray, vocab: Vocab, word: String): Float {
            val id = vocab.id(word)
            if (id < numExact) {
                var s = exactBias[id]
                for (d in 0 until dim) s += h[d] * exact[id * dim + d]
                return s
            }
            var s = 0f
            for (b in vocab.buckets(word, numBuckets)) {
                s += hashedBias[b]
                for (d in 0 until dim) s += h[d] * hashed[b * dim + d]
            }
            return s
        }
    }

    /**
     * The model's words, one per line of its vocab.txt, numbered from 1 (0 is the empty place
     * after the context). A word not there, in its case or lowercase, is numbered [outside].
     */
    class Vocab(lines: List<String>, val outside: Int) {
        private val ids = HashMap<String, Int>(lines.size * 2)
        private val lower = HashMap<String, Int>()
        init {
            lines.forEachIndexed { i, w ->
                ids[w] = i + 1
                val l = w.lowercase()
                if (l != w) lower[l] = i + 1
            }
        }

        private val words = lines

        fun id(word: String): Int = ids[word] ?: lower[word.lowercase()] ?: outside

        /** The word numbered [id], or null. */
        fun word(id: Int): String? = words.getOrNull(id - 1)

        /** The two hash buckets (of [count], a power of two) standing in for a word not in the vocabulary. */
        fun buckets(word: String, count: Int): IntArray {
            val shift = 64 - Integer.numberOfTrailingZeros(count)
            val key = Wyhash.hash(word.toByteArray(Charsets.UTF_8))
            return intArrayOf(((A0 * key) ushr shift).toInt(), ((A1 * key) ushr shift).toInt())
        }

        companion object {
            private val A0 = 0x9E3779B97F4A7C15uL.toLong()
            private val A1 = 0x517CC1B727220A95uL.toLong()
        }
    }

    override fun score(before: String, candidates: List<String>): FloatArray? {
        if (candidates.isEmpty()) return null
        val h = vector(before) ?: return null
        // as log-probabilities: less the log of the sum over its words, so different contexts compare
        // (worked out once per context: the same words are often weighed again)
        val z = if (h.contentEquals(lastH)) lastZ else out.logSum(h).also { lastH = h; lastZ = it }
        return FloatArray(candidates.size) { out.score(h, vocab, candidates[it].lowercase().replace('’', '\'')) - z }
    }

    private var lastH: FloatArray? = null
    private var lastZ = 0f

    override fun predict(before: String, n: Int): List<Pair<String, Float>>? {
        val h = vector(before) ?: return null
        val all = out.scoreAll(h)
        val z = out.logSum(h, all)
        return top(all, n * 4).mapNotNull { id -> vocab.word(id + 1)?.takeIf { w -> w.all { it.isLetter() || it == '\'' } && w[0].isLetter() }?.let { it to all[id] - z } }.take(n)
    }

    /** The model's vector after the last words of [before], or null with none. */
    private fun vector(before: String): FloatArray? {
        // FUTO only asks it with some context: with none, it isn't trained to say much
        val ctx = WordLm.lastWords(before, CONTEXT).ifEmpty { return null }
        val ids = LongArray(CONTEXT)
        val hashes = LongArray(CONTEXT * 2)
        ctx.forEachIndexed { i, w ->
            val id = vocab.id(w)
            ids[i] = id.toLong()
            if (id >= out.numExact) vocab.buckets(w, out.numBuckets).forEachIndexed { k, b -> hashes[i * 2 + k] = b.toLong() }
        }
        val y = module.forward(
            EValue.from(Tensor.fromBlob(ids, longArrayOf(1, CONTEXT.toLong()))),
            EValue.from(Tensor.fromBlob(hashes, longArrayOf(1, CONTEXT.toLong(), 2))),
        )[0].toTensor().dataAsFloatArray // [1, 16, dim]: the vector after each place
        val at = maxOf(0, ctx.size - 1)
        return FloatArray(out.dim) { y[at * out.dim + it] }
    }

    override fun close() = module.destroy()

    /** The indices of the [k] largest of [a], largest first. */
    private fun top(a: FloatArray, k: Int): List<Int> {
        val heap = java.util.PriorityQueue<Int>(k + 1, compareBy { a[it] })
        for (i in a.indices) { if (heap.size < k) heap += i else if (a[i] > a[heap.peek()!!]) { heap.poll(); heap += i } }
        return heap.sortedByDescending { a[it] }
    }

    companion object {
        /** The words of context the model reads. */
        const val CONTEXT = 16
        const val CODENAME = "chosen_planarian"

        /** Loads the model (copied out of the APK once, since ExecuTorch reads files) and its vocabulary. */
        fun load(context: Context): FutoContextLm {
            val dir = File(context.noBackupFilesDir, "swipe").apply { mkdirs() }
            val f = File(dir, "context_lm.pte")
            val size = context.assets.openFd("swipe/context_lm.pte").use { it.length }
            if (f.length() != size) context.assets.open("swipe/context_lm.pte").use { i -> f.outputStream().use { i.copyTo(it) } }
            val module = Module.load(f.absolutePath)
            val e = module.execute("get_embeddings")
            fun arr(i: Int) = e[i].toTensor().dataAsFloatArray
            val exactBias = arr(1)
            val embeddings = Embeddings(arr(0).size / exactBias.size, arr(0), exactBias, arr(2), arr(3))
            val lines = context.assets.open("swipe/context_vocab.txt").bufferedReader().readLines().map { it.trimEnd('\r') }
            return FutoContextLm(module, Vocab(lines, embeddings.numExact), embeddings)
        }
    }
}

/** wyhash (Wang Yi's public-domain hash), as FUTO's context model buckets the words it doesn't know. */
object Wyhash {
    private val S0 = 0xa0761d6478bd642fuL.toLong()
    private val S1 = 0xe7037ed1a0b428dbuL.toLong()
    private val S2 = 0x8ebc6af09c88c6e3uL.toLong()
    private val S3 = 0x589965cc75374cc3uL.toLong()

    /** The 128-bit product of [a] and [b], unsigned, its halves xored. */
    fun mix(a: Long, b: Long): Long = (a * b) xor unsignedMultiplyHigh(a, b)

    private fun unsignedMultiplyHigh(a: Long, b: Long): Long {
        val aLo = a and 0xffffffffL; val aHi = a ushr 32
        val bLo = b and 0xffffffffL; val bHi = b ushr 32
        val lolo = aLo * bLo
        val hilo = aHi * bLo
        val lohi = aLo * bHi
        val hihi = aHi * bHi
        val cross = (lolo ushr 32) + (hilo and 0xffffffffL) + lohi
        return hihi + (hilo ushr 32) + (cross ushr 32)
    }

    private fun r8(p: ByteArray, i: Int): Long {
        var v = 0L
        for (k in 7 downTo 0) v = (v shl 8) or (p[i + k].toLong() and 0xff)
        return v
    }
    private fun r4(p: ByteArray, i: Int): Long {
        var v = 0L
        for (k in 3 downTo 0) v = (v shl 8) or (p[i + k].toLong() and 0xff)
        return v
    }
    private fun r3(p: ByteArray, k: Int): Long =
        ((p[0].toLong() and 0xff) shl 16) or ((p[k shr 1].toLong() and 0xff) shl 8) or (p[k - 1].toLong() and 0xff)

    fun hash(p: ByteArray, seed0: Long = 0L): Long {
        val len = p.size
        var seed = seed0 xor mix(seed0 xor S0, S1)
        val a: Long
        val b: Long
        if (len <= 16) {
            if (len >= 4) {
                val o = (len shr 3) shl 2
                a = (r4(p, 0) shl 32) or r4(p, o)
                b = (r4(p, len - 4) shl 32) or r4(p, len - 4 - o)
            } else if (len > 0) {
                a = r3(p, len); b = 0
            } else {
                a = 0; b = 0
            }
        } else {
            var i = 0
            if (len > 48) {
                var see1 = seed; var see2 = seed
                while (i + 48 <= len) {
                    seed = mix(r8(p, i) xor S1, r8(p, i + 8) xor seed)
                    see1 = mix(r8(p, i + 16) xor S2, r8(p, i + 24) xor see1)
                    see2 = mix(r8(p, i + 32) xor S3, r8(p, i + 40) xor see2)
                    i += 48
                }
                while (i + 16 <= len) { seed = mix(r8(p, i) xor S1, r8(p, i + 8) xor seed); i += 16 }
                seed = seed xor see1 xor see2
            } else {
                while (i + 16 <= len) { seed = mix(r8(p, i) xor S1, r8(p, i + 8) xor seed); i += 16 }
            }
            a = r8(p, len - 16)
            b = r8(p, len - 8)
        }
        return mix(S1 xor len.toLong(), mix(a xor S1, b xor seed))
    }
}
