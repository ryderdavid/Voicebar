package com.ryderdavid.voicebar.voice

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * voicebar-495c.10: dictations as Voicebar typed them and as the speaker then left them after fixing by hand,
 * shown to the cleanup as examples of how they like their words written. Only real fixes count: the
 * typed words still found in the field (not a rewrite, not deleted), and something other than spacing
 * changed. The newest [MAX] are kept, one per dictation, in the app's private files; the latest few go
 * into the cleanup prompt.
 */
class CleanupExamples(private val file: File?) {
    data class Example(val typed: String, val kept: String)

    private var items: MutableList<Example>? = null

    @Synchronized fun all(): List<Example> = load().toList()

    /** [typed] was left in the field as [kept]: remembered (replacing an earlier version of the same dictation) when it's a real fix. */
    @Synchronized fun note(typed: String, kept: String): Boolean {
        if (!isFix(typed, kept)) return false
        val list = load()
        val i = list.indexOfFirst { it.typed == typed }
        val e = Example(clip(typed), clip(kept))
        if (i >= 0) { if (list[i] == e) return false; list.removeAt(i) }
        list.add(e)
        while (list.size > MAX) list.removeAt(0)
        save(list)
        return true
    }

    @Synchronized fun clear() { items = mutableListOf(); file?.delete() }

    /** For the cleanup prompt; empty when there are none. */
    @Synchronized fun promptSection(limit: Int = PROMPT_LIMIT): String = section(load().takeLast(limit))

    private fun load(): MutableList<Example> {
        items?.let { return it }
        val list = runCatching {
            val a = JSONArray(file!!.readText())
            (0 until a.length()).map { a.getJSONObject(it) }.map { Example(it.getString("typed"), it.getString("kept")) }
                .filter { isFix(it.typed, it.kept) } // saved before unrelated text was refused (voicebar-qojk)
        }.getOrDefault(emptyList()).toMutableList()
        items = list
        return list
    }

    private fun save(list: List<Example>) {
        val f = file ?: return
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("typed", it.typed).put("kept", it.kept)) }
        runCatching { f.writeText(a.toString()) }
    }

    companion object {
        const val MAX = 30
        const val PROMPT_LIMIT = 5
        private const val MAX_CHARS = 400

        private fun clip(s: String) = if (s.length <= MAX_CHARS) s else s.take(MAX_CHARS).trimEnd() + "…"

        private fun squash(s: String) = s.trim().replace(Regex("\\s+"), " ")

        /** Something other than spacing changed, and it's still mostly the dictation. */
        fun isFix(typed: String, kept: String): Boolean =
            typed.isNotBlank() && kept.isNotBlank() && squash(typed) != squash(kept) && !otherText(typed, kept)

        /** The field's text around the dictation, or the next one, taken for a fix: too many words come or go. */
        private fun otherText(typed: String, kept: String): Boolean {
            val (shared, before, after) = CleanupAdditions.shared(typed, kept)
            val room = maxOf(3, before * 3 / 10)
            return after - shared > room || before - shared > room
        }

        fun section(examples: List<Example>): String {
            if (examples.isEmpty()) return ""
            val sb = StringBuilder("Earlier dictations as you cleaned them up, then as the speaker fixed them by hand. " +
                "Follow the same habits (wording, punctuation, capitals, numbers) where they apply; don't copy their content:\n")
            examples.forEach { sb.append("- You wrote: \"").append(it.typed).append("\"\n  They kept: \"").append(it.kept).append("\"\n") }
            return sb.toString().trim()
        }
    }
}
