package com.ryderdavid.voicebar.extensions

import android.content.Context
import android.content.SharedPreferences
import com.ryderdavid.voicebar.AppLog
import org.json.JSONObject
import java.io.File

/**
 * Every extension: the built-in ones (assets/extensions/<folder>/plugin.json) and those installed
 * from zips (files/extensions/<id>/). Which are on, their settings and their remembered answers.
 */
class Extensions private constructor(private val context: Context) {
    data class Entry(val manifest: Manifest, val builtIn: Boolean, val readme: String?)

    /** A lookup's remembered value for one app: where it came from, and whether it's locked. */
    data class Answer(val value: String, val from: String, val locked: Boolean)

    private val prefs: SharedPreferences = context.getSharedPreferences("extensions", Context.MODE_PRIVATE)
    private val installedDir get() = File(context.filesDir, "extensions")
    private val answersDir get() = File(context.filesDir, "extensions-answers")
    private val listeners = mutableListOf<() -> Unit>()

    @Volatile private var entries: List<Entry>? = null
    @Volatile var version = 0
        private set

    fun all(): List<Entry> = entries ?: load().also { entries = it }

    fun get(id: String) = all().firstOrNull { it.manifest.id == id }

    fun enabled(id: String) = prefs.getBoolean("on.$id", false)

    /** The enabled extensions, in the order listed. */
    fun active() = all().filter { enabled(it.manifest.id) }

    /**
     * What the extensions that are on add to the dictation cleanup's instructions, one paragraph
     * each; "" when none does. One whose needed settings are empty adds nothing.
     */
    fun cleanupInstructions(): String = active().mapNotNull { e ->
        val template = e.manifest.cleanup ?: return@mapNotNull null
        if (missing(e.manifest.id).isNotEmpty()) return@mapNotNull null
        Template.render(template, empty = "not given") { n -> if (n.startsWith("setting.")) setting(e.manifest.id, n.removePrefix("setting.")) else null }
    }.joinToString("\n\n")

    fun setEnabled(id: String, on: Boolean) {
        prefs.edit().putBoolean("on.$id", on).apply()
        if (id == Manifest.PASSCODES && !on) Passcodes.clear()
        changed()
    }

    fun setting(id: String, key: String): String =
        prefs.getString("set.$id.$key", null) ?: get(id)?.manifest?.settings?.firstOrNull { it.key == key }?.default.orEmpty()

    /** Settings its suggestions need that are still empty: until they're filled in it offers nothing. */
    fun missing(id: String): List<Manifest.Setting> = get(id)?.manifest?.needed.orEmpty().filter { setting(id, it.key).isBlank() }

    /** Whether it has settings and every one is empty (for one whose settings are all optional: nothing to offer yet). */
    fun blank(id: String): Boolean = get(id)?.manifest?.settings.orEmpty().let { s -> s.isNotEmpty() && s.all { setting(id, it.key).isBlank() } }

    /** Fills the settings marked `"from"` with what the phone's contact card ([card]) has; how many were filled. */
    fun fillFromCard(id: String, card: Map<String, String>): Int {
        val m = get(id)?.manifest ?: return 0
        var n = 0
        for (s in m.settings) { val v = s.from?.let(card::get) ?: continue; setSetting(id, s.key, v); n++ }
        return n
    }

    fun setSetting(id: String, key: String, value: String) { prefs.edit().putString("set.$id.$key", value.trim()).apply(); changed() }

    /** Called (on any thread) when anything here changes. */
    fun listen(listener: () -> Unit) = synchronized(listeners) { listeners += listener }

    private fun changed() {
        version++
        synchronized(listeners) { listeners.toList() }.forEach { runCatching { it() } }
    }

    /** Installs or updates from a zip; it stays off until switched on. Throws with the reasons it can't. */
    fun install(zip: ByteArray): Entry {
        val contents = ZipPlugin.read(zip)
        val manifest = Manifest.parse(contents.manifest)
        if (builtIns().any { it.manifest.id == manifest.id }) throw Manifest.Invalid(listOf("\"${manifest.id}\" is the id of a built-in extension; pick another"))
        val dir = File(installedDir, manifest.id).apply { mkdirs() }
        File(dir, "plugin.json").writeText(contents.manifest)
        File(dir, "README.md").let { if (contents.readme != null) it.writeText(contents.readme) else it.delete() }
        entries = null
        AppLog.log("ext", "installed ${manifest.id} ${manifest.version}")
        changed()
        return get(manifest.id)!!
    }

    fun remove(id: String) {
        if (get(id)?.builtIn != false) return
        File(installedDir, id).deleteRecursively()
        File(answersDir, "$id.json").delete()
        synchronized(answerCache) { answerCache.remove(id) }
        prefs.edit().apply { prefs.all.keys.filter { it == "on.$id" || it.startsWith("set.$id.") }.forEach(::remove) }.apply()
        entries = null
        AppLog.log("ext", "removed $id")
        changed()
    }

    // ------------------------------------------------------------ remembered answers

    private val answerCache = HashMap<String, JSONObject>()

    private fun answers(id: String): JSONObject = synchronized(answerCache) {
        answerCache.getOrPut(id) { runCatching { JSONObject(File(answersDir, "$id.json").readText()) }.getOrElse { JSONObject() } }
    }

    private fun saveAnswers(id: String) {
        val text = synchronized(answerCache) { answers(id).toString() }
        runCatching { answersDir.mkdirs(); File(answersDir, "$id.json").writeText(text) }
    }

    fun answer(id: String, lookup: String, app: String): Answer? = synchronized(answerCache) {
        answers(id).optJSONObject(lookup)?.optJSONObject(app)?.let { Answer(it.optString("value"), it.optString("from"), it.optBoolean("locked")) }
            ?.takeIf { it.value.isNotEmpty() }
    }

    /** Every remembered answer of one extension: lookup → app → answer. */
    fun answers(id: String, lookup: String): Map<String, Answer> = synchronized(answerCache) {
        val o = answers(id).optJSONObject(lookup) ?: return emptyMap()
        o.keys().asSequence().mapNotNull { app -> answer(id, lookup, app)?.let { app to it } }.toMap()
    }

    /** Saves an answer, unless a locked one is there already (and [force] is off: an edit by hand). */
    fun putAnswer(id: String, lookup: String, app: String, answer: Answer, force: Boolean = false): Boolean {
        synchronized(answerCache) {
            val all = answers(id)
            val forLookup = all.optJSONObject(lookup) ?: JSONObject().also { all.put(lookup, it) }
            if (!force && forLookup.optJSONObject(app)?.optBoolean("locked") == true) return false
            forLookup.put(app, JSONObject().put("value", answer.value).put("from", answer.from).put("locked", answer.locked))
        }
        saveAnswers(id)
        changed()
        return true
    }

    fun forget(id: String, lookup: String, app: String) {
        synchronized(answerCache) { answers(id).optJSONObject(lookup)?.remove(app) }
        saveAnswers(id)
        changed()
    }

    // ------------------------------------------------------------ loading

    private fun builtIns(): List<Entry> = runCatching {
        // a phone lists the folders; Robolectric lists the files inside them
        context.assets.list("extensions").orEmpty().map { it.substringBefore('/') }.distinct().sorted().mapNotNull { folder ->
            runCatching {
                val json = context.assets.open("extensions/$folder/plugin.json").bufferedReader().use { it.readText() }
                val readme = runCatching { context.assets.open("extensions/$folder/README.md").bufferedReader().use { it.readText() } }.getOrNull()
                Entry(Manifest.parse(json, builtIn = true), builtIn = true, readme)
            }.onFailure { AppLog.log("ext", "built-in $folder unreadable: ${it.message}") }.getOrNull()
        }
    }.getOrDefault(emptyList())

    private fun load(): List<Entry> {
        val builtIn = builtIns()
        val installed = installedDir.listFiles().orEmpty().sortedBy { it.name }.mapNotNull { dir ->
            runCatching {
                Entry(Manifest.parse(File(dir, "plugin.json").readText()), builtIn = false,
                    File(dir, "README.md").takeIf { it.exists() }?.readText())
            }.onFailure { AppLog.log("ext", "installed ${dir.name} unreadable: ${it.message}") }.getOrNull()
        }.filter { e -> builtIn.none { it.manifest.id == e.manifest.id } }
        return builtIn + installed
    }

    companion object {
        @Volatile private var instance: Extensions? = null
        fun of(context: Context): Extensions = instance ?: synchronized(this) {
            instance ?: Extensions(context.applicationContext).also { instance = it }
        }

        /** For tests: forget the shared instance. */
        internal fun reset() { instance = null }
    }
}
