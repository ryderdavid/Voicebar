package com.ryderdavid.voicebar.extensions

import android.os.SystemClock
import com.ryderdavid.voicebar.AppLog
import java.util.concurrent.Executors

/**
 * Works out a lookup's value for an app (openspec/changes/extensions): a remembered answer, else one
 * question to a fast model, else the fallback. A value is locked the first time it goes into a field,
 * so a company keeps one address. While a question is out (at most [WAIT_MS]) there is no value yet,
 * so the strip doesn't show the fallback and then change under the thumb.
 */
class Lookups(
    private val extensions: Extensions,
    private val asker: Asker,
    private val onAnswer: () -> Unit,
    private val clock: () -> Long = { SystemClock.uptimeMillis() },
) {
    /** Blocking: [question] put to [model] (luna, haiku or cleanup), the reply's words or null. */
    fun interface Asker { fun ask(model: String, question: String): String? }

    private val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "ext-lookup").apply { isDaemon = true } }
    /** extension/lookup/app → when the question went out (asked once per app per process). */
    private val asked = HashMap<String, Long>()
    private val settled = HashSet<String>()

    /** The value now, or null while the model is being asked (or nothing can be worked out). */
    fun value(ext: Manifest, lookup: Manifest.Lookup, app: AppFacts): String? {
        extensions.answer(ext.id, lookup.name, app.id)?.let { if (it.locked || it.from != FALLBACK) return it.value }
        val fallback = lookup.fallback?.let { Template.render(it) { n -> app.value(n) } }?.let { clean(it, lookup.expect) }
        // a question still goes out with a blank in it (most apps prove no websites)
        val question = lookup.ask?.let { Template.render(it, empty = "none") { n -> app.value(n) } } ?: return fallback
        val key = "${ext.id}/${lookup.name}/${app.id}"
        synchronized(asked) {
            if (key in settled) return fallback
            val since = asked[key]
            if (since == null) {
                asked[key] = clock()
                executor.execute { ask(ext, lookup, app, question, key) }
                return null
            }
            return if (clock() - since >= WAIT_MS) fallback else null
        }
    }

    private fun ask(ext: Manifest, lookup: Manifest.Lookup, app: AppFacts, question: String, key: String) {
        val reply = runCatching { asker.ask(lookup.model, question) }.getOrNull()
        val value = reply?.let { clean(it, lookup.expect) }
        AppLog.log("ext", "${ext.id}: asked ${lookup.model} about ${app.id}: ${value ?: "no usable answer"}")
        if (value != null) extensions.putAnswer(ext.id, lookup.name, app.id, Extensions.Answer(value, MODEL, locked = false))
        synchronized(asked) { settled += key }
        onAnswer()
    }

    /** A suggestion with [values] went into a field: keep those values for this app from now on. */
    fun lock(ext: Manifest, app: AppFacts, values: Map<String, String>) {
        for ((name, value) in values) {
            val existing = extensions.answer(ext.id, name, app.id)
            if (existing?.locked == true) continue
            extensions.putAnswer(ext.id, name, app.id, Extensions.Answer(value, existing?.from ?: FALLBACK, locked = true))
        }
    }

    companion object {
        const val WAIT_MS = 3000L
        const val MODEL = "model"
        const val FALLBACK = "fallback"
        const val EDITED = "edited"
        private val DOMAIN = Regex("[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+")

        /** The answer tidied for [expect]: a bare domain (no scheme, www or path), or one line of text; null if unusable. */
        fun clean(reply: String, expect: Manifest.Expect): String? {
            val line = reply.trim().lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.trim('`', '"', '\'', '*') ?: return null
            return when (expect) {
                Manifest.Expect.TEXT -> line.take(200).ifBlank { null }
                Manifest.Expect.DOMAIN -> line.lowercase().removePrefix("https://").removePrefix("http://").removePrefix("www.")
                    .substringBefore('/').trimEnd('.').takeIf { DOMAIN.matches(it) && it.length <= 253 }
            }
        }
    }
}
