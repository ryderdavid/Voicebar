package com.ryderdavid.voicebar.voice

import org.json.JSONArray
import org.json.JSONObject

/**
 * A byte-level BPE tokenizer (GPT-2's scheme, as SmolLM2 uses it) read from a Hugging Face
 * tokenizer.json: the text is split into pieces (each digit alone, then GPT-2's pattern), each
 * piece's UTF-8 bytes are spelled in GPT-2's printable byte alphabet, and pairs are merged by rank.
 * Special tokens aren't looked for in the text: it's only ever typed words.
 */
class BpeTokenizer(private val vocab: Map<String, Int>, merges: List<Pair<String, String>>, private val splitDigits: Boolean = true) {
    private val ranks = HashMap<String, Int>(merges.size * 2).apply { merges.forEachIndexed { i, (a, b) -> put("$a $b", i) } }
    private val cache = object : LinkedHashMap<String, IntArray>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, IntArray>?) = size > 4096
    }

    private val byId: Array<String?> by lazy {
        arrayOfNulls<String>((vocab.values.maxOrNull() ?: -1) + 1).also { a -> for ((t, i) in vocab) a[i] = t }
    }

    /**
     * Token [id] as a word: its letters (and apostrophes), and whether it starts with a space; null
     * when it's anything else (a piece with digits, punctuation or other bytes).
     */
    fun word(id: Int): Pair<String, Boolean>? {
        val t = byId.getOrNull(id) ?: return null
        val space = t.startsWith(SPACE)
        val w = if (space) t.substring(1) else t
        if (w.isEmpty() || w.any { !(it in 'a'..'z' || it in 'A'..'Z' || it == '\'') } || !w[0].isLetter()) return null
        return w to space
    }

    fun encode(text: String): IntArray {
        val out = ArrayList<Int>()
        for (piece in pieces(text)) out.addAll(encodePiece(piece).asList())
        return out.toIntArray()
    }

    private fun encodePiece(piece: String): IntArray = cache.getOrPut(piece) {
        val bytes = piece.toByteArray(Charsets.UTF_8)
        var parts = bytes.map { BYTE_CHARS[it.toInt() and 0xff].toString() }
        while (parts.size > 1) {
            var best = -1
            var bestRank = Int.MAX_VALUE
            for (i in 0 until parts.size - 1) {
                val r = ranks["${parts[i]} ${parts[i + 1]}"] ?: continue
                if (r < bestRank) { bestRank = r; best = i }
            }
            if (best < 0) break
            // merge every occurrence of that pair, left to right
            val a = parts[best]; val b = parts[best + 1]
            val merged = ArrayList<String>(parts.size)
            var i = 0
            while (i < parts.size) {
                if (i < parts.size - 1 && parts[i] == a && parts[i + 1] == b) { merged += a + b; i += 2 } else { merged += parts[i]; i++ }
            }
            parts = merged
        }
        parts.flatMap { p -> vocab[p]?.let { listOf(it) } ?: p.map { c -> vocab[c.toString()] ?: 0 } }.toIntArray()
    }

    /** The pieces BPE runs on: digits one by one, then GPT-2's split of the rest. */
    fun pieces(text: String): List<String> {
        val chunks = if (!splitDigits) listOf(text) else buildList {
            val b = StringBuilder()
            for (c in text) {
                if (Character.isDigit(c)) { if (b.isNotEmpty()) { add(b.toString()); b.setLength(0) }; add(c.toString()) } else b.append(c)
            }
            if (b.isNotEmpty()) add(b.toString())
        }
        return chunks.flatMap { c -> PATTERN.findAll(c).map { it.value }.toList() }
    }

    companion object {
        /** GPT-2's stand-in for a space byte, at the start of a token that begins a word. */
        private const val SPACE = 'Ġ'
        private val PATTERN = Regex("""'s|'t|'re|'ve|'m|'ll|'d| ?\p{L}+| ?\p{N}+| ?[^\s\p{L}\p{N}]+|\s+(?!\S)|\s+""")

        /** GPT-2's printable stand-in for each byte. */
        private val BYTE_CHARS: CharArray = run {
            val direct = (('!'.code..'~'.code) + ('¡'.code..'¬'.code) + ('®'.code..'ÿ'.code)).toSet()
            var n = 0
            CharArray(256) { b -> if (b in direct) b.toChar() else (256 + n++).toChar() }
        }

        /** From a Hugging Face tokenizer.json (a BPE model). */
        fun fromJson(json: String): BpeTokenizer {
            val model = JSONObject(json).getJSONObject("model")
            val v = model.getJSONObject("vocab")
            val vocab = HashMap<String, Int>(v.length() * 2)
            for (k in v.keys()) vocab[k] = v.getInt(k)
            val m = model.getJSONArray("merges")
            val merges = ArrayList<Pair<String, String>>(m.length())
            for (i in 0 until m.length()) {
                val e = m.get(i)
                merges += if (e is JSONArray) e.getString(0) to e.getString(1) else (e as String).let { s -> s.substringBefore(' ') to s.substringAfter(' ') }
            }
            return BpeTokenizer(vocab, merges)
        }
    }
}
