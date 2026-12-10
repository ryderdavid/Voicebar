package com.ryderdavid.voicebar.tuning

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * The saved tuning profiles: each a full set of changed values, with what it changed from the one
 * before it and why, in plain words. One is in use at a time (or none: the built-in values).
 * Every accepted change saves a new numbered profile and leaves the older ones as they were, so
 * any earlier state can be picked again.
 *
 * Files: `<dir>/profiles/<id>.json`, and `<dir>/active` naming the one in use.
 */
class TuningStore(private val dir: File) {
    /** One changed setting: what it was in the parent profile, what it is here, and what you'd notice. */
    data class Change(val id: String, val from: Any?, val to: Any?, val note: String)

    data class Profile(
        val id: String,
        /** A short name, like "Less eager autocorrect". */
        val name: String,
        /** What changed at this version, in plain words. */
        val summary: String,
        val created: Long,
        /** The profile this one was made from ([BUILT_IN] for the built-in values). */
        val parent: String,
        val changes: List<Change>,
        /** Everything that differs from the built-in values. */
        val values: Map<String, Any>,
        /** What the person said that led to it, when it came from feedback. */
        val request: String = "",
    ) {
        fun toJson(): JSONObject = JSONObject().apply {
            put("format", FORMAT); put("version", 1)
            put("id", id); put("name", name); put("summary", summary); put("created", created); put("parent", parent)
            put("request", request)
            put("changes", JSONArray().apply {
                for (c in changes) put(JSONObject().put("id", c.id).put("from", wire(c.from)).put("to", wire(c.to)).put("note", c.note))
            })
            put("values", JSONObject().apply { for ((k, v) in values) put(k, wire(v)) })
        }
    }

    private val profiles get() = File(dir, "profiles")
    private val activeFile get() = File(dir, "active")

    /** Newest first. */
    @Synchronized fun list(): List<Profile> =
        (profiles.listFiles { f -> f.name.endsWith(".json") } ?: emptyArray())
            .mapNotNull { runCatching { parse(JSONObject(it.readText())) }.getOrNull() }
            .sortedWith(compareByDescending<Profile> { it.created }.thenByDescending { it.id })

    @Synchronized fun get(id: String): Profile? =
        File(profiles, "$id.json").takeIf { id != BUILT_IN && it.isFile }?.let { runCatching { parse(JSONObject(it.readText())) }.getOrNull() }

    /** The id of the profile in use, [BUILT_IN] when none is (or the one named is gone). */
    @Synchronized fun activeId(): String =
        runCatching { activeFile.readText().trim() }.getOrNull()?.takeIf { get(it) != null } ?: BUILT_IN

    /** The values of the profile in use (empty for the built-in ones). */
    fun activeValues(): Map<String, Any> = get(activeId())?.values ?: emptyMap()

    /** Puts [id] in use ([BUILT_IN] for none) and lays its values over the running settings. */
    @Synchronized fun activate(id: String): Boolean {
        val profile = get(id)
        if (id != BUILT_IN && profile == null) return false
        dir.mkdirs()
        write(activeFile, id)
        Tuning.apply(profile?.values ?: emptyMap())
        return true
    }

    /**
     * Saves [proposed] values (laid over the profile in use) as the next numbered profile and puts
     * it in use. Returns null when nothing would change.
     */
    @Synchronized fun adopt(name: String, summary: String, proposed: Map<String, Any?>, notes: Map<String, String>, request: String, now: Long = System.currentTimeMillis()): Profile? {
        val parent = activeId()
        val before = get(parent)?.values ?: emptyMap()
        val merged = LinkedHashMap<String, Any?>(before).apply { putAll(proposed) }
        val after = Tuning.clean(merged)
        val changes = (before.keys + after.keys).distinct().mapNotNull { id ->
            val spec = Tuning.spec(id) ?: return@mapNotNull null
            val from = before[id] ?: spec.default
            val to = after[id] ?: spec.default
            if (Tuning.same(from, to)) null else Change(id, from, to, notes[id].orEmpty())
        }
        if (changes.isEmpty()) return null
        val profile = Profile(nextId(), name.trim().ifBlank { "Tuning change" }.take(60), summary.trim(), now, parent, changes, after, request.trim().take(2000))
        save(profile)
        activate(profile.id)
        return profile
    }

    @Synchronized fun save(profile: Profile) {
        profiles.mkdirs()
        write(File(profiles, "${profile.id}.json"), profile.toJson().toString(2))
    }

    /** Removes [id]; if it was in use, the built-in values take over. */
    @Synchronized fun delete(id: String) {
        val wasActive = activeId() == id
        File(profiles, "$id.json").delete()
        if (wasActive) activate(BUILT_IN)
    }

    /** A profile shared from another phone: saved under the next number, not put in use. Null if it isn't one. */
    @Synchronized fun import(json: String, now: Long = System.currentTimeMillis()): Profile? {
        val o = runCatching { JSONObject(json) }.getOrNull()?.takeIf { it.optString("format") == FORMAT } ?: return null
        val source = runCatching { parse(o) }.getOrNull() ?: return null
        val values = Tuning.clean(source.values)
        val changes = values.map { (id, v) -> Change(id, Tuning.spec(id)!!.default, v, source.changes.firstOrNull { it.id == id }?.note.orEmpty()) }
        return Profile(nextId(), source.name, source.summary, now, BUILT_IN, changes, values, source.request).also(::save)
    }

    private fun nextId(): String {
        val n = (profiles.list() ?: emptyArray()).mapNotNull { it.removeSuffix(".json").removePrefix("v").toIntOrNull() }.maxOrNull() ?: 0
        return "v${n + 1}"
    }

    private fun write(file: File, text: String) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(file)) { file.writeText(text); tmp.delete() }
    }

    companion object {
        const val BUILT_IN = "built-in"
        const val FORMAT = "voicebar-tuning"

        private fun wire(v: Any?): Any = when (v) { is Float -> v.toDouble(); null -> JSONObject.NULL; else -> v }

        internal fun parse(o: JSONObject): Profile {
            val values = LinkedHashMap<String, Any?>()
            o.optJSONObject("values")?.let { v -> for (k in v.keys()) values[k] = v.get(k) }
            val changes = o.optJSONArray("changes")?.let { a ->
                (0 until a.length()).map { a.getJSONObject(it) }.map { c ->
                    val spec = Tuning.spec(c.getString("id"))
                    Change(c.getString("id"), spec?.coerce(c.opt("from")) ?: c.opt("from"), spec?.coerce(c.opt("to")) ?: c.opt("to"), c.optString("note"))
                }
            } ?: emptyList()
            return Profile(o.getString("id"), o.optString("name"), o.optString("summary"), o.optLong("created"),
                o.optString("parent", BUILT_IN), changes, Tuning.clean(values), o.optString("request"))
        }
    }
}
