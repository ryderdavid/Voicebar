package com.ryderdavid.voicebar.voice

import com.ryderdavid.voicebar.CleanupModels
import com.ryderdavid.voicebar.Prefs
import org.junit.Assume.assumeTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File
import kotlin.test.Test

/**
 * Compares settings for the typing check on fixed typed sentences with known fixes
 * (assets/semantic_typing.tsv), through the app's own request and parser: time per check and
 * how many come back exactly right. Paid API calls, so it only runs when VOICEBAR_EVAL_KEY_FILE
 * names a file holding an Anthropic key (read once, never printed). Results:
 * build/typing-model-eval.tsv. Settings: VOICEBAR_EVAL_SETTINGS ("model:effort,..."); cases:
 * every VOICEBAR_EVAL_EVERY-th row (default 4, about 25).
 */
@RunWith(RobolectricTestRunner::class)
class TypingModelEvalTest {
    @Test fun compareTypingCheckSettings() {
        val keyFile = System.getenv("VOICEBAR_EVAL_KEY_FILE")
        assumeTrue("set VOICEBAR_EVAL_KEY_FILE to run the paid comparison", !keyFile.isNullOrBlank() && File(keyFile).exists())
        val key = File(keyFile!!).readText().trim()
        val context = RuntimeEnvironment.getApplication()
        Prefs.get(context).edit().putBoolean(Prefs.CLOUD_TYPING, true).commit()
        val settings = (System.getenv("VOICEBAR_EVAL_SETTINGS") ?: "claude-opus-5-5:high,claude-opus-5-5:low,claude-haiku-5-5:low,claude-haiku-5-5:medium")
            .split(',').map { it.substringBefore(':') to it.substringAfter(':') }
        val every = System.getenv("VOICEBAR_EVAL_EVERY")?.toIntOrNull() ?: 4
        val rows = File("src/main/assets/semantic_typing.tsv").readLines().filter { it.count { c -> c == '\t' } == 2 }
            .filterIndexed { i, _ -> i % every == 0 }
        val out = StringBuilder("setting\tcase\tresult\tms\tactual\n")
        val summary = StringBuilder()
        for ((model, effort) in settings) {
            val times = ArrayList<Long>()
            var right = 0; var unavailable = 0
            for (row in rows) {
                val (label, raw, wanted) = row.split('\t')
                val original = raw.replace("\\n", "\n"); val expected = wanted.replace("\\n", "\n")
                // a fresh checker each time: its back-off after a failure runs on Robolectric's paused clock
                val checker = CloudTypingSentenceModel(choice = { CleanupModels.Choice(model, CleanupModels.Provider.ANTHROPIC, key) }, effort = effort)
                val started = System.nanoTime()
                val reply = checker.check(context, original, emptyList()) { true }
                val ms = (System.nanoTime() - started) / 1_000_000
                val actual = reply.text?.let { TypingCleanup.parse(original, it)?.after } ?: original
                val result = when { !reply.completed -> "UNAVAILABLE"; actual == expected -> "PASS"; else -> "FAIL" }
                if (result == "PASS") right++
                if (result == "UNAVAILABLE") unavailable++
                times += ms
                out.append("$model:$effort\t$label\t$result\t$ms\t${actual.replace("\n", "\\n")}\n")
            }
            times.sort()
            fun pct(p: Double) = times[((times.size - 1) * p).toInt()]
            summary.append("$model:$effort\tright ${right}/${rows.size}\tunavailable $unavailable\tmedian ${pct(0.5)} ms\tp90 ${pct(0.9)} ms\n")
        }
        File("build").mkdirs()
        File("build/typing-model-eval.tsv").writeText(out.toString())
        File("build/typing-model-eval-summary.txt").writeText(summary.toString())
        println(summary)
    }
}
