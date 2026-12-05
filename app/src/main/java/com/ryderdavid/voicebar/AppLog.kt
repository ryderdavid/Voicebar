package com.ryderdavid.voicebar

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * What Voicebar did in the last [KEEP_MS] (five minutes), in memory, to copy into a bug report
 * from Settings › How to use it. Events and short excerpts, never keys; nothing leaves the phone
 * unless you paste it somewhere.
 *
 * voicebar-m2q: the same lines are also saved (the last [SAVED_BYTES] or so, two files that take
 * turns) so a problem can still be read after the five minutes, and copied to Android's log under
 * [TAG] so they can be read over USB. The saved files are in the app's own folder on the phone.
 */
object AppLog {
    const val KEEP_MS = 5 * 60_000L
    private const val MAX_LINES = 3000
    private val lines = ArrayDeque<Pair<Long, String>>()
    private val time = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    const val TAG = "VoicebarApp"
    /** Each saved file's size before the other takes over: the two hold about this much together. */
    const val SAVED_BYTES = 2L * 1024 * 1024
    @Volatile private var dir: File? = null
    private val writer by lazy { Executors.newSingleThreadExecutor { r -> Thread(r, "applog").apply { isDaemon = true } } }
    private val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

    /** Start saving lines in [folder] (made if needed). */
    fun attach(folder: File) {
        if (folder.isDirectory || folder.mkdirs()) dir = folder
    }

    fun log(tag: String, msg: String, t: Throwable? = null) {
        val now = System.currentTimeMillis()
        val line = "$tag: $msg" + (t?.let { " (${it.javaClass.simpleName}: ${it.message?.take(120)})" } ?: "")
        synchronized(lines) {
            lines.addLast(now to line)
            trim(now)
        }
        // memory events are in Android's log already, under their own tag
        if (tag != "memory") runCatching { android.util.Log.i(TAG, line) }
        val d = dir ?: return
        runCatching { writer.execute { save(d, now, line) } }
    }

    private fun current(d: File) = File(d, "applog.txt")
    private fun older(d: File) = File(d, "applog.1.txt")

    private fun save(d: File, now: Long, line: String) = runCatching {
        val f = current(d)
        if (f.length() > SAVED_BYTES) { older(d).delete(); f.renameTo(older(d)) }
        val time = synchronized(stamp) { stamp.format(Date(now)) }
        current(d).appendText("$time  $line\n")
    }

    /** Everything saved, oldest first (the last [SAVED_BYTES] to twice that). */
    fun saved(): String {
        val d = dir ?: return ""
        // let lines still being written land first
        runCatching { writer.submit {}.get(2, java.util.concurrent.TimeUnit.SECONDS) }
        return listOf(older(d), current(d)).filter { it.exists() }.joinToString("") { runCatching { it.readText() }.getOrDefault("") }.trim()
    }

    /** A short, single-line excerpt of something said or typed. */
    fun excerpt(text: String?, n: Int = 60): String =
        if (text.isNullOrEmpty()) "\"\"" else "\"" + text.replace(Regex("\\s+"), " ").take(n) + (if (text.length > n) "…" else "") + "\" (${text.length} chars)"

    fun text(now: Long = System.currentTimeMillis()): String = synchronized(lines) {
        trim(now)
        lines.joinToString("\n") { (t, l) -> time.format(Date(t)) + "  " + l }
    }

    fun clear() {
        synchronized(lines) { lines.clear() }
        dir?.let { d -> runCatching { writer.execute { current(d).delete(); older(d).delete() } } }
    }

    /**
     * Android's own log for this app (logcat, this process only) over the same five minutes:
     * warnings, crashes, and what the system said about Voicebar. Only warnings and errors unless
     * [everything]: the rest is the system's window and keyboard chatter, hundreds of lines a minute.
     * Blocking; call off the main thread.
     */
    fun systemLog(everything: Boolean = false, now: Long = System.currentTimeMillis()): String = runCatching {
        val since = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(Date(now - KEEP_MS))
        val args = mutableListOf("logcat", "-d", "-v", "time", "--pid=${android.os.Process.myPid()}", "-T", since)
        if (!everything) args += "*:W"
        val p = ProcessBuilder(args).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().use { it.readText() }
        p.waitFor()
        out.lines().takeLast(1500).joinToString("\n").trim()
    }.getOrElse { "(couldn't read the system log: ${it.message})" }

    /** Everything, for a bug report: the app's events (or all those saved), then the system log. */
    fun report(header: String, everything: Boolean = false, all: Boolean = false): String =
        header + (if (all) "\n\n== Voicebar events (saved) ==\n" + saved().ifBlank { "(none)" }
            else "\n\n== Voicebar events (last 5 minutes) ==\n" + text().ifBlank { "(none)" }) +
            "\n\n== Android log for Voicebar (last 5 minutes, ${if (everything) "everything" else "warnings and errors"}) ==\n" +
            systemLog(everything).ifBlank { "(none)" }

    private fun trim(now: Long) {
        while (lines.isNotEmpty() && (now - lines.first().first > KEEP_MS || lines.size > MAX_LINES)) lines.removeFirst()
    }
}
