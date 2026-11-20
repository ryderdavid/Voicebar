package com.ryderdavid.voicebar.voice

import android.content.Context
import android.os.Process
import com.ryderdavid.voicebar.Prefs
import java.util.concurrent.atomic.AtomicBoolean

/** Shell-only diagnostics: fixed synthetic sentences, configured provider, no editor or key output. */
object SemanticSelfTest {
    private val running = AtomicBoolean(false)
    @Volatile private var report = "not run"
    @Volatile private var failures = ""
    fun status() = report + failures

    fun start(context: Context, smoke: Boolean = false) {
        if (!running.compareAndSet(false, true)) return
        report = "running"
        failures = ""
        val app = context.applicationContext
        Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            try {
                if (!Prefs.get(app).getBoolean(Prefs.CLOUD_TYPING, Prefs.DEFAULT_CLOUD_TYPING)) {
                    report = "disabled"; return@Thread
                }
                val selected = CloudTypingSentenceModel.configuredModel(app) ?: run { report = "missing credential"; return@Thread }
                if (smoke && selected.model != CloudTypingSentenceModel.OPENAI_MODEL) {
                    report = "GPT-6.2 Sol requires an OpenAI key"; return@Thread
                }
                val provider = selected.provider.name
                val checker = CloudTypingSentenceModel()
                val cases = if (smoke) listOf("initial_work\tWorm until this is solved\tWork until this is solved")
                else app.assets.open("semantic_typing.tsv").bufferedReader().use { it.readLines() }
                val failed = mutableListOf<String>()
                var completed = 0
                for (line in cases) {
                    val (label, raw, wanted) = line.split('\t')
                    val source = raw.replace("\\n", "\n")
                    val expected = wanted.replace("\\n", "\n")
                    val reply = checker.check(app, source, emptyList()) { running.get() }
                    if (!reply.completed) {
                        report = "unavailable provider=$provider completed=$completed/${cases.size} case=$label"
                        return@Thread
                    }
                    val actual = reply.text?.let { TypingCleanup.parse(source, it)?.after } ?: source
                    if (actual != expected) {
                        failed += label
                        // Only fixed synthetic corpus data, never an editor snapshot or credential.
                        failures = (failures + "\n$label actual=$actual reply=${reply.text}").take(16000)
                    }
                    completed++
                    report = "running provider=$provider completed=$completed/${cases.size} failed=${failed.joinToString(",")}"
                }
                report = "finished provider=$provider passed=${completed - failed.size}/$completed failed=${failed.joinToString(",")}"
            } catch (_: Exception) {
                report = "diagnostic failed"
            } finally { running.set(false) }
        }, "voicebar-semantic-self-test").apply { isDaemon = true }.start()
    }
}
