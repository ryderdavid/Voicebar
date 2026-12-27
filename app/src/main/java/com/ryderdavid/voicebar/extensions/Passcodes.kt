package com.ryderdavid.voicebar.extensions

/**
 * voicebar-f11u: the one-time codes caught from notifications. In memory only: never saved, logged
 * or sent anywhere. Each lasts [KEEP_MS] from when it arrived, or until it's typed.
 */
object Passcodes {
    const val KEEP_MS = 5 * 60_000L

    class Code(val text: String, val app: String, val appName: String, val at: Long) {
        // never the code itself, wherever this gets printed
        override fun toString() = "Code(from $app)"
    }

    private val codes = ArrayList<Code>()
    /** Codes seen, so a notification posted again doesn't bring back one that was typed or ran out. */
    private val seen = LinkedHashSet<String>()
    private val listeners = ArrayList<() -> Unit>()

    /** When Android last hid a notification's contents from us, and when we last found a code; 0 for never. */
    @Volatile var hiddenAt = 0L
        private set
    @Volatile var foundAt = 0L
        private set

    /** Adds [code]; false when it was seen before or is already too old. */
    fun add(code: Code, now: Long = System.currentTimeMillis()): Boolean {
        synchronized(this) {
            if (now - code.at >= KEEP_MS || !seen.add("${code.app}/${code.text}")) return false
            while (seen.size > 50) seen.remove(seen.first())
            codes += code
            foundAt = now
        }
        tell()
        return true
    }

    fun hidden(now: Long = System.currentTimeMillis()) { hiddenAt = now; tell() }

    fun newest(now: Long = System.currentTimeMillis()): Code? = synchronized(this) {
        codes.removeAll { now - it.at >= KEEP_MS }
        codes.maxByOrNull { it.at }
    }

    fun used(code: Code) { synchronized(this) { codes.removeAll { it.text == code.text } }; tell() }

    fun clear() { synchronized(this) { codes.clear(); seen.clear(); hiddenAt = 0; foundAt = 0 }; tell() }

    /** [l] is called, on any thread, when there's a new code, one goes, or one was hidden. */
    fun listen(l: () -> Unit) = synchronized(listeners) { listeners += l; Unit }
    fun unlisten(l: () -> Unit) = synchronized(listeners) { listeners -= l; Unit }
    private fun tell() = synchronized(listeners) { listeners.toList() }.forEach { it() }
}
