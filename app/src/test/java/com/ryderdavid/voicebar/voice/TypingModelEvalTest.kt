package com.ryderdavid.voicebar.voice

import com.ryderdavid.voicebar.CleanupModels
import com.ryderdavid.voicebar.Prefs
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.test.Test

/**
 * Compares settings for the typing check on fixed typed sentences with known fixes
 * (assets/semantic_typing.tsv), through the app's own request and parser: time per check and
 * how many come back exactly right. Paid API calls, so it only runs when VOICEBAR_EVAL_KEY_FILE
 * names a file holding an Anthropic key (read once, never printed). Results:
 * build/typing-model-eval.tsv. Settings: VOICEBAR_EVAL_SETTINGS ("model:effort,..."); cases:
 * every VOICEBAR_EVAL_EVERY-th row (default 4, about 25).
 *
 * For Claude, effort "off" turns thinking off at the lowest effort.
 *
 * Gemini models ("gemini-…:low", effort is the thinking level, "none" turns thinking off,
 * "default" sends none) use VOICEBAR_EVAL_GEMINI_KEY_FILE and the same prompt and parser.
 * Google's "busy" answers (503) are counted, then retried twice so the quality still gets measured.
 */
@RunWith(RobolectricTestRunner::class)
class TypingModelEvalTest {
    @Test fun compareTypingCheckSettings() {
        fun keyFrom(name: String) = System.getenv(name)?.takeIf { it.isNotBlank() && File(it).exists() }?.let { File(it).readText().trim() }
        val key = keyFrom("VOICEBAR_EVAL_KEY_FILE")
        val geminiKey = keyFrom("VOICEBAR_EVAL_GEMINI_KEY_FILE")
        assumeTrue("set VOICEBAR_EVAL_KEY_FILE or VOICEBAR_EVAL_GEMINI_KEY_FILE to run the paid comparison", key != null || geminiKey != null)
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
            var right = 0; var unavailable = 0; var busy = 0
            val gemini = model.startsWith("gemini-")
            if (if (gemini) geminiKey == null else key == null) { summary.append("$model:$effort\tskipped: no key\n"); continue }
            for (row in rows) {
                val (label, raw, wanted) = row.split('\t')
                val original = raw.replace("\\n", "\n"); val expected = wanted.replace("\\n", "\n")
                val started = System.nanoTime()
                val text: String?
                var ms: Long
                if (gemini) {
                    var answer = geminiCheck(model, effort, geminiKey!!, original)
                    if (answer.status == 503) busy++
                    for (wait in listOf(1000L, 3000L)) {
                        if (answer.status != 503) break
                        Thread.sleep(wait)
                        answer = geminiCheck(model, effort, geminiKey, original)
                    }
                    text = answer.text; ms = answer.ms
                } else {
                    // a fresh checker each time: its back-off after a failure runs on Robolectric's paused clock
                    // "off": no thinking, at the lowest effort
                    val checker = CloudTypingSentenceModel(choice = { CleanupModels.Choice(model, CleanupModels.Provider.ANTHROPIC, key!!) },
                        effort = if (effort == "off") "low" else effort, think = effort != "off")
                    text = checker.check(context, original, emptyList()) { true }.takeIf { it.completed }?.text
                    ms = (System.nanoTime() - started) / 1_000_000
                }
                val actual = text?.let { TypingCleanup.parse(original, it)?.after } ?: original
                val result = when { text == null -> "UNAVAILABLE"; actual == expected -> "PASS"; else -> "FAIL" }
                if (result == "PASS") right++
                if (result == "UNAVAILABLE") unavailable++
                times += ms
                out.append("$model:$effort\t$label\t$result\t$ms\t${actual.replace("\n", "\\n")}\n")
            }
            times.sort()
            fun pct(p: Double) = times[((times.size - 1) * p).toInt()]
            summary.append("$model:$effort\tright ${right}/${rows.size}\tunavailable $unavailable\tbusy first try $busy\tmedian ${pct(0.5)} ms\tp90 ${pct(0.9)} ms\n")
        }
        File("build").mkdirs()
        File("build/typing-model-eval.tsv").writeText(out.toString())
        File("build/typing-model-eval-summary.txt").writeText(summary.toString())
        println(summary)
    }

    private class Answer(val text: String?, val status: Int, val ms: Long)

    private val http = OkHttpClient.Builder().callTimeout(30, TimeUnit.SECONDS).build()

    /** One Gemini typing check with the app's sentence prompt; the time is this call's alone. */
    private fun geminiCheck(model: String, effort: String, key: String, original: String): Answer {
        val generation = JSONObject().put("maxOutputTokens", 4096)
        when (effort) {
            "default" -> {}
            "none" -> generation.put("thinkingConfig", JSONObject().put("thinkingBudget", 0))
            else -> generation.put("thinkingConfig", JSONObject().put("thinkingLevel", effort))
        }
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", TypingCleanup.SYSTEM))))
            .put("contents", JSONArray().put(JSONObject().put("role", "user")
                .put("parts", JSONArray().put(JSONObject().put("text", TypingCleanup.user(original))))))
            .put("generationConfig", generation)
        val request = Request.Builder().url("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
            .header("x-goog-api-key", key)
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        val started = System.nanoTime()
        return try {
            http.newCall(request).execute().use { response ->
                val raw = response.body?.string()
                val ms = (System.nanoTime() - started) / 1_000_000
                if (!response.isSuccessful || raw == null) return Answer(null, response.code, ms)
                val candidate = JSONObject(raw).optJSONArray("candidates")?.optJSONObject(0)
                val parts = candidate?.optJSONObject("content")?.optJSONArray("parts")
                val text = parts?.let { p -> (0 until p.length()).mapNotNull { i ->
                    p.optJSONObject(i)?.takeUnless { it.optBoolean("thought") }?.optString("text")
                }.joinToString("") }
                Answer(text?.takeIf { candidate?.optString("finishReason") == "STOP" && it.isNotBlank() }, response.code, ms)
            }
        } catch (e: java.io.IOException) {
            Answer(null, 0, (System.nanoTime() - started) / 1_000_000)
        }
    }
}
