package com.ryderdavid.voicebar.extensions

import org.json.JSONArray
import org.json.JSONObject

/**
 * An extension's `plugin.json`, read and checked (openspec/changes/extensions). Declarative only:
 * nothing in it is code, so a zip can add suggestions but never run anything on the phone.
 */
data class Manifest(
    val id: String,
    val name: String,
    val version: String,
    val description: String,
    val settings: List<Setting>,
    val lookups: Map<String, Lookup>,
    val suggestions: List<Suggestion>,
    /** A built-in extension backed by VoiceBar's own code (one of [NATIVE]); zips can't have one. */
    val native: String? = null,
    /**
     * Extra instructions for the dictation cleanup while it's on (a template over its settings).
     * Built-in extensions only: an instruction to the cleanup model from a zip could rewrite what
     * someone says.
     */
    val cleanup: String? = null,
) {
    /**
     * [optional]: its suggestions are simply hidden while it's empty, so it isn't asked for on setup.
     * [from]: the part of the phone's own contact card it can be filled from (one of [ContactCard.FIELDS]).
     */
    data class Setting(val key: String, val label: String, val hint: String, val default: String,
        val optional: Boolean = false, val from: String? = null)

    /** A value worked out per app: asked of [model] once ([ask]), checked by [expect], else [fallback]. */
    data class Lookup(val name: String, val ask: String?, val model: String, val expect: Expect, val fallback: String?)

    enum class Expect { DOMAIN, TEXT }

    /** [copy]: also put it on the clipboard when it goes in (for a password manager, say). */
    data class Suggestion(val fields: Set<FieldKind>, val text: String, val copy: Boolean = false)

    /** The lookups a suggestion's template uses (to lock them when it goes in). */
    fun lookupsIn(template: String): List<String> =
        Template.names(template).filter { it.startsWith("lookup.") }.map { it.removePrefix("lookup.") }

    val asksModel get() = lookups.values.any { it.ask != null }

    /** The settings its suggestions can't do without. */
    val needed get() = settings.filter { s -> !s.optional &&
        (suggestions.any { "setting.${s.key}" in Template.names(it.text) } || cleanup?.let { "setting.${s.key}" in Template.names(it) } == true) }

    /** Whether any setting can be filled from the phone's own contact card. */
    val fromContactCard get() = settings.any { it.from != null }

    class Invalid(val problems: List<String>) : Exception(problems.joinToString("; "))

    companion object {
        const val FORMAT = 1
        val ID = Regex("[a-z0-9][a-z0-9.-]{1,63}")
        private val KEY = Regex("[a-z][a-z0-9_]{0,31}")
        val MODELS = setOf("luna", "haiku", "cleanup")
        /** voicebar-c1w: the password manager's own suggestions in the strip (Android 11+ inline autofill). */
        const val INLINE_AUTOFILL = "inline-autofill"
        /** voicebar-f11u: one-time codes caught from notifications ([PasscodeListener]). */
        const val PASSCODES = "passcodes"
        val NATIVE = setOf(INLINE_AUTOFILL, PASSCODES)

        /** The manifest in [json], or [Invalid] listing every problem found. */
        fun parse(json: String, builtIn: Boolean = false): Manifest {
            val problems = mutableListOf<String>()
            val o = runCatching { JSONObject(json) }.getOrElse { throw Invalid(listOf("plugin.json isn't valid JSON: ${it.message}")) }
            val format = o.optInt("format", -1)
            if (format != FORMAT) problems += "\"format\" must be $FORMAT"
            val id = o.optString("id")
            if (!ID.matches(id)) problems += "\"id\" must be 2–64 lowercase letters, digits, dots or dashes"
            val name = o.optString("name").trim()
            if (name.isEmpty()) problems += "\"name\" is missing"
            val settings = mutableListOf<Setting>()
            o.optJSONArray("settings")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val s = arr.optJSONObject(i)
                    val key = s?.optString("key").orEmpty()
                    if (s == null || !KEY.matches(key)) { problems += "settings[$i]: \"key\" must be lowercase letters, digits or _"; continue }
                    if (settings.any { it.key == key }) problems += "settings: \"$key\" appears twice"
                    val from = s.optString("from").ifBlank { null }
                    if (from != null && from !in ContactCard.FIELDS) problems += "settings[$i]: \"from\" must be one of ${ContactCard.FIELDS.joinToString()}"
                    settings += Setting(key, s.optString("label").ifBlank { key }, s.optString("hint"), s.optString("default"),
                        s.optBoolean("optional", false), from)
                }
            }
            val lookups = linkedMapOf<String, Lookup>()
            o.optJSONObject("lookups")?.let { obj ->
                for (key in obj.keys()) {
                    val l = obj.optJSONObject(key)
                    if (l == null || !KEY.matches(key)) { problems += "lookups: \"$key\" must be an object named with lowercase letters, digits or _"; continue }
                    val ask = l.optString("ask").ifBlank { null }
                    val fallback = l.optString("fallback").ifBlank { null }
                    if (ask == null && fallback == null) problems += "lookups.$key: needs \"ask\", \"fallback\" or both"
                    val model = l.optString("model", "luna")
                    if (model !in MODELS) problems += "lookups.$key: \"model\" must be one of ${MODELS.joinToString()}"
                    val expect = when (l.optString("expect", "text")) {
                        "domain" -> Expect.DOMAIN
                        "text" -> Expect.TEXT
                        else -> { problems += "lookups.$key: \"expect\" must be domain or text"; Expect.TEXT }
                    }
                    lookups[key] = Lookup(key, ask, model, expect, fallback)
                }
            }
            val native = o.optString("native").ifBlank { null }
            if (native != null && (!builtIn || native !in NATIVE)) problems += "\"native\" is only for VoiceBar's own built-in extensions"
            val suggestions = mutableListOf<Suggestion>()
            val arr = o.optJSONArray("suggestions") ?: JSONArray()
            val cleanup = o.optJSONObject("cleanup")?.optString("instructions")?.trim()?.ifBlank { null }
            if (o.has("cleanup") && !builtIn) problems += "\"cleanup\" is only for VoiceBar's own built-in extensions"
            else if (o.has("cleanup") && cleanup == null) problems += "cleanup: \"instructions\" is missing"
            if (arr.length() == 0 && native == null && cleanup == null) problems += "\"suggestions\" needs at least one entry"
            for (i in 0 until arr.length()) {
                val s = arr.optJSONObject(i) ?: run { problems += "suggestions[$i] must be an object"; null } ?: continue
                val kinds = mutableSetOf<FieldKind>()
                val f = s.optJSONArray("fields")
                if (f == null || f.length() == 0) problems += "suggestions[$i]: \"fields\" needs at least one of ${FieldKind.NAMES.joinToString()}"
                else for (j in 0 until f.length()) {
                    val kind = FieldKind.named(f.optString(j))
                    if (kind == null) problems += "suggestions[$i]: unknown field kind \"${f.optString(j)}\"" else kinds += kind
                }
                val text = s.optString("text")
                if (text.isBlank()) problems += "suggestions[$i]: \"text\" is missing"
                suggestions += Suggestion(kinds, text, s.optBoolean("copy", false))
            }
            // every name a template uses must exist: a typo would otherwise hide the suggestion silently
            fun check(where: String, template: String, lookupsAllowed: Boolean) {
                Template.problem(template)?.let { problems += "$where: $it"; return }
                for (n in Template.names(template)) {
                    val ok = when {
                        n in Template.APP_NAMES -> true
                        n.startsWith("setting.") -> settings.any { it.key == n.removePrefix("setting.") }
                        n.startsWith("lookup.") -> lookupsAllowed && n.removePrefix("lookup.") in lookups
                        else -> false
                    }
                    if (!ok) problems += "$where: unknown name {$n}"
                }
            }
            for ((k, l) in lookups) {
                l.ask?.let { check("lookups.$k.ask", it, lookupsAllowed = false) }
                l.fallback?.let { check("lookups.$k.fallback", it, lookupsAllowed = false) }
            }
            suggestions.forEachIndexed { i, s -> if (s.text.isNotBlank()) check("suggestions[$i].text", s.text, lookupsAllowed = true) }
            cleanup?.let { check("cleanup.instructions", it, lookupsAllowed = false) }
            if (problems.isNotEmpty()) throw Invalid(problems)
            return Manifest(id, name, o.optString("version").ifBlank { "1" }, o.optString("description").trim(), settings, lookups, suggestions, native, cleanup)
        }
    }
}
