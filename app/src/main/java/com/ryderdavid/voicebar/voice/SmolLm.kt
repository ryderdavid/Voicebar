package com.ryderdavid.voicebar.voice

import android.content.Context
import org.pytorch.executorch.EValue
import org.pytorch.executorch.Module
import org.pytorch.executorch.Tensor
import kotlin.math.exp
import kotlin.math.ln

/**
 * Hugging Face's SmolLM2-135M (Apache 2.0) as Software Mansion exported it for ExecuTorch (8-bit,
 * XNNPACK, with a key-value cache): a small but real language model that reads the text before
 * the word, punctuation and all, and weighs each candidate token by token. Downloaded once (about
 * 175 MB) when chosen in Settings.
 *
 * The context goes through the model once and stays in its cache; each candidate is then run on
 * top of it from the same place, overwriting the one before (the model only looks back from where
 * it's told it is). The next word's context mostly starts the same way, so only what's new is run.
 */
class SmolLm private constructor(private val module: Module, private val tok: BpeTokenizer) : WordLm {
    override val name = NAME
    override val jointScores = true

    /** The tokens in the cache, from place 0 on, that the next [score] can build on. */
    private var cached = IntArray(0)

    override fun score(before: String, candidates: List<String>): FloatArray? {
        if (candidates.isEmpty()) return null
        val (text, space) = contextOf(before)
        val ctx = intArrayOf(BOS) + tok.encode(text).let { if (it.size > MAX_CONTEXT) it.copyOfRange(it.size - MAX_CONTEXT, it.size) else it }
        // what's in the cache already: only the rest is run (at least the last token, for its odds)
        var k = 0
        while (k < ctx.size && k < cached.size && ctx[k] == cached[k]) k++
        k = minOf(k, ctx.size - 1)
        val next = logSoftmax(run(ctx.copyOfRange(k, ctx.size), k))
        cached = ctx
        return FloatArray(candidates.size) { c ->
            val ids = tok.encode((if (space) " " else "") + candidates[c])
            if (ids.isEmpty()) return@FloatArray Float.NEGATIVE_INFINITY
            var s = next[ids[0]]
            for (j in 1 until ids.size) s += logSoftmax(run(intArrayOf(ids[j - 1]), ctx.size + j - 1))[ids[j]]
            s
        }
    }

    override fun predict(before: String, n: Int): List<Pair<String, Float>>? {
        val (text, space) = contextOf(before)
        val ctx = intArrayOf(BOS) + tok.encode(text).let { if (it.size > MAX_CONTEXT) it.copyOfRange(it.size - MAX_CONTEXT, it.size) else it }
        var k = 0
        while (k < ctx.size && k < cached.size && ctx[k] == cached[k]) k++
        k = minOf(k, ctx.size - 1)
        val next = logSoftmax(run(ctx.copyOfRange(k, ctx.size), k))
        cached = ctx
        // the likeliest tokens that are whole words with the right space before them (a word after a
        // space starts with one; the field's first word doesn't)
        val wantSpace = space || text.isNotEmpty()
        val heap = java.util.PriorityQueue<Int>(PREDICT_TOKENS + 1, compareBy { next[it] })
        for (i in next.indices) { if (heap.size < PREDICT_TOKENS) heap += i else if (next[i] > next[heap.peek()!!]) { heap.poll(); heap += i } }
        return heap.sortedByDescending { next[it] }.mapNotNull { id ->
            tok.word(id)?.takeIf { it.second == wantSpace }?.let { it.first to next[id] }
        }.distinctBy { it.first.lowercase() }.take(n)
    }

    /** The model's next-token logits after [tokens], placed from [pos] on. */
    private fun run(tokens: IntArray, pos: Int): FloatArray {
        val t = Tensor.fromBlob(LongArray(tokens.size) { tokens[it].toLong() }, longArrayOf(1, tokens.size.toLong()))
        val p = Tensor.fromBlob(longArrayOf(pos.toLong()), longArrayOf(1))
        return module.forward(EValue.from(t), EValue.from(p))[0].toTensor().dataAsFloatArray
    }

    override fun close() = module.destroy()

    companion object {
        const val NAME = "SmolLM2-135M"
        private const val BOS = 1
        /** The context's tokens the model reads, at most (a few sentences). */
        private const val MAX_CONTEXT = 96
        /** The likeliest next tokens looked through for whole words. */
        private const val PREDICT_TOKENS = 60

        private const val BASE = "https://huggingface.co/software-mansion/SmolLM2-ExecuTorch/resolve/f3ae600d5e957d9a7f216f6c55788315a9fe2f3c/"
        val pack = ModelPack(NAME, "smollm2-135m", BASE, listOf(
            ModelPack.File("model.pte", 173_005_952, "9eac1f8076069fcd7583024d16dc412251d1ce3f13359991229526010a0ce380", remote = "135m/xnnpack/smollm2_135m_xnnpack_8da8w.pte"),
            ModelPack.File("tokenizer.json", 2_104_556, "9ca9acddb6525a194ec8ac7a87f24fbba7232a9a15ffa1af0c1224fcd888e47c"),
        ))

        fun ready(context: Context) = pack.ready(context)

        /** Loads the downloaded model, and runs it once so the first word doesn't wait for its setup. */
        fun load(context: Context): SmolLm {
            val module = Module.load(pack.file(context, "model.pte").absolutePath, Module.LOAD_MODE_MMAP)
            val tok = BpeTokenizer.fromJson(pack.file(context, "tokenizer.json").readText())
            return SmolLm(module, tok).also { it.score("Hello", listOf("there")) }
        }

        /**
         * The text the model reads before the word, and whether the word starts with a space: the
         * text since a sentence start at most [WINDOW] characters back (so it starts the same way
         * word after word, and the cache keeps its work), without the space before the word.
         */
        fun contextOf(before: String): Pair<String, Boolean> {
            var start = maxOf(0, before.length - WINDOW)
            if (start > 0) {
                var i = start
                while (i < before.length) {
                    val c = before[i - 1]
                    if (c == '\n' || (c == ' ' && i >= 2 && before[i - 2] in ".?!")) break
                    i++
                }
                start = if (i < before.length) i else before.indexOf(' ', start).let { if (it < 0) start else it + 1 }
            }
            val text = before.substring(start)
            return if (text.endsWith(" ")) text.dropLast(1) to true else text to false
        }
        private const val WINDOW = 320

        fun logSoftmax(x: FloatArray): FloatArray {
            var m = Float.NEGATIVE_INFINITY
            for (v in x) if (v > m) m = v
            var sum = 0.0
            for (v in x) sum += exp((v - m).toDouble())
            val z = m + ln(sum).toFloat()
            return FloatArray(x.size) { x[it] - z }
        }
    }
}
