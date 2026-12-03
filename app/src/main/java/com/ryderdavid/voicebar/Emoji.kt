package com.ryderdavid.voicebar

/**
 * The emoji panel's data: its groups of emoji, in order (assets/emoji/emoji.tsv, built by
 * scripts/build-emoji-data.py), each emoji with whether it takes a skin tone and its search words.
 */
class EmojiSet(val groups: List<Group>) {
    class Group(val id: String, val emoji: List<Emoji>)
    class Emoji(val text: String, val tones: Boolean, val words: String)

    private val byText by lazy { groups.flatMap { it.emoji }.associateBy { it.text } }

    /** The emoji [text] is (with any skin tone taken off), if it's one of ours. */
    fun find(text: String): Emoji? = byText[text] ?: byText[EmojiTones.base(text)]

    /**
     * Emoji whose words have one starting with each of [query]'s: those with a whole word for each
     * first ("heart": ❤️ before 🥰's "hearts"), then in the panel's order; each emoji once.
     */
    fun search(query: String, limit: Int = 64): List<Emoji> {
        val parts = query.lowercase().split(' ').filter { it.isNotBlank() }
        if (parts.isEmpty()) return emptyList()
        return groups.asSequence().flatMap { it.emoji }.distinctBy { it.text }.mapNotNull { e ->
            val words = e.words.split(' ', '-')
            var whole = 0
            for (p in parts) when {
                words.any { it == p } -> whole++
                words.none { it.startsWith(p) } -> return@mapNotNull null
            }
            e to whole
        }.sortedByDescending { it.second }.take(limit).map { it.first }.toList()
    }

    companion object {
        /** From group<TAB>emoji<TAB>tones<TAB>words lines. */
        fun parse(lines: Sequence<String>): EmojiSet {
            val groups = LinkedHashMap<String, MutableList<Emoji>>()
            for (l in lines) {
                val f = l.split('\t')
                if (f.size < 3 || f[1].isEmpty()) continue
                groups.getOrPut(f[0]) { mutableListOf() } += Emoji(f[1], f[2] == "1", f.getOrElse(3) { "" })
            }
            return EmojiSet(groups.map { (id, e) -> Group(id, e) })
        }
    }
}

/** Skin tones (the five Fitzpatrick modifiers) on an emoji that takes one. */
object EmojiTones {
    val MODIFIERS = listOf("🏻", "🏼", "🏽", "🏾", "🏿")

    /** [e] in skin tone [tone] (1 to 5; 0 for none): the modifier straight after its first character, in place of its variation selector. */
    fun apply(e: String, tone: Int): String {
        if (tone !in 1..5) return e
        val first = Character.charCount(e.codePointAt(0))
        val rest = e.substring(first).removePrefix("️")
        return e.substring(0, first) + MODIFIERS[tone - 1] + rest
    }

    /** [e] without its skin tone, back as listed (the variation selector a bare symbol needs comes back too). */
    fun base(e: String): String {
        val tone = MODIFIERS.firstOrNull { e.contains(it) } ?: return e
        return e.replace(tone, "")
    }

    /** Which tone [e] has (1 to 5), or 0. */
    fun of(e: String): Int = MODIFIERS.indexOfFirst { e.contains(it) } + 1
}

/** What the panel remembers: recent emoji (newest first, as typed, tone and all) and each emoji's last tone. */
class EmojiMemory(private val load: (String) -> String?, private val save: (String, String) -> Unit) {
    fun recent(): List<String> = load(RECENT)?.split('\n')?.filter { it.isNotEmpty() }.orEmpty()

    fun used(e: String) {
        save(RECENT, (listOf(e) + recent().filter { it != e }).take(MAX_RECENT).joinToString("\n"))
    }

    /** The tone last picked for [base] (1 to 5), or 0. */
    fun tone(base: String): Int = tones()[base] ?: 0

    fun setTone(base: String, tone: Int) {
        val all = tones().toMutableMap().apply { if (tone == 0) remove(base) else put(base, tone) }
        save(TONES, all.entries.joinToString("\n") { "${it.key}\t${it.value}" })
    }

    private fun tones(): Map<String, Int> = load(TONES)?.split('\n')?.mapNotNull { l ->
        val t = l.indexOf('\t')
        if (t <= 0) null else l.substring(0, t) to (l.substring(t + 1).toIntOrNull() ?: 0)
    }?.toMap().orEmpty()

    companion object {
        const val RECENT = "emoji_recent"
        const val TONES = "emoji_tones"
        const val MAX_RECENT = 32
    }
}
