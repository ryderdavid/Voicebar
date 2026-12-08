package com.ryderdavid.voicebar.voice

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * Gemini 4 Hydrogen through Google's Interactions API (POST /v1beta/interactions, key in
 * x-goog-api-key). Every request is first made as OpenAI's Responses API body ([OpenAICleanupRequest]
 * and the others) and translated here, so the cleanup, Send check, fix and Send finder ask the same
 * thing whichever model is chosen. Thinking is "low", the lowest Hydrogen takes ("minimal" is refused);
 * temperature is left out, as Google asks for Gemini 4.
 */
object GeminiRequest {
    const val HYDROGEN = "gemini-4-hydrogen"
    const val URL = "https://generativelanguage.googleapis.com/v1beta/interactions"
    const val THINKING = "low"
    /** max_output_tokens counts thinking too: this much on top of what the reply itself needs. */
    const val THINKING_ROOM = 2048

    fun request(apiKey: String, body: String, url: String = URL): Request = Request.Builder()
        .url(url)
        .header("x-goog-api-key", apiKey)
        .post(body.toRequestBody("application/json".toMediaType()))
        .build()

    /**
     * An OpenAI Responses body ([openAI]: model, instructions, input, max_output_tokens) as an
     * Interactions body for [model]. Only text goes: a screenshot in the input is left out.
     */
    fun fromOpenAI(openAI: String, model: String): String {
        val o = JSONObject(openAI)
        val out = JSONObject().put("model", model)
        o.optString("instructions").ifBlank { null }?.let { out.put("system_instruction", it) }
        out.put("input", inputText(o.opt("input")))
        val max = o.optInt("max_output_tokens", 1024)
        out.put("generation_config", JSONObject().put("thinking_level", THINKING).put("max_output_tokens", max + THINKING_ROOM))
        out.put("store", false)
        return out.toString()
    }

    /** The input's text: a string as it is; a list of messages or content items, their text parts joined. */
    private fun inputText(input: Any?): String = when (input) {
        is String -> input
        is JSONArray -> (0 until input.length()).mapNotNull { input.opt(it) }.joinToString("\n") { item ->
            when (item) {
                is JSONObject -> item.optJSONArray("content")?.let(::inputText)
                    ?: item.optString("text").takeIf { item.optString("type").let { t -> t == "input_text" || t == "text" } }.orEmpty()
                else -> item.toString()
            }
        }.trim()
        else -> ""
    }

    /** The reply's text: every text item of the model_output steps (thought steps skipped). */
    fun text(response: String): String? = runCatching {
        val steps = JSONObject(response).getJSONArray("steps")
        val sb = StringBuilder()
        for (i in 0 until steps.length()) {
            val step = steps.optJSONObject(i) ?: continue
            if (step.optString("type") != "model_output") continue
            val content = step.optJSONArray("content") ?: continue
            for (j in 0 until content.length()) {
                val c = content.optJSONObject(j) ?: continue
                if (c.optString("type") == "text") sb.append(c.optString("text"))
            }
        }
        sb.toString()
    }.getOrNull()?.ifBlank { null }

    fun status(response: String): String? = runCatching { JSONObject(response).optString("status").ifBlank { null } }.getOrNull()

    /** Why the reply is unfinished (incomplete, failed…), or null when it completed or doesn't say. */
    fun unfinished(response: String): String? = status(response)?.takeUnless { it == "completed" }

    /** Input and output tokens; thinking is billed as output, so it's counted there. */
    fun usage(response: String): Pair<Long, Long>? = runCatching {
        val u = JSONObject(response).getJSONObject("usage")
        u.optLong("total_input_tokens") to (u.optLong("total_output_tokens") + u.optLong("total_thought_tokens"))
    }.getOrNull()
}

/** Cleanup with Gemini 4 Hydrogen: the same instructions, reply format and checks as Luna's ([OpenAICleaner]). */
class GeminiCleaner(
    private val apiKey: String,
    private val model: String,
    private val client: OkHttpClient,
    private val url: String = GeminiRequest.URL,
    private val dictionary: () -> String = { "" },
    private val screen: () -> String = { "" },
    private val children: () -> Boolean = { false },
    private val around: () -> Around? = { null },
    private val sending: () -> Boolean = { false },
    private val onUsage: ((model: String, input: Long, output: Long) -> Unit)? = null,
) : Cleaner {
    @Volatile override var problem: String? = null
        private set
    @Volatile override var seam = Infill.Seam()
        private set
    override val service = "Gemini"

    override fun clean(raw: String): String? = clean("", raw)
    override fun clean(cleaned: String, raw: String): String? = run(cleaned, raw, paused = false)
    override fun cleanAtPause(cleaned: String, raw: String): String? = run(cleaned, raw, paused = true)

    private fun run(cleaned: String, raw: String, paused: Boolean): String? =
        twice(paused, service) { once(cleaned, raw, paused) }

    private fun once(cleaned: String, raw: String, paused: Boolean): Pair<String?, Boolean> {
        val aroundNow = around()
        val screenNow = screen()
        val openAI = OpenAICleanupRequest.body(cleaned, raw, model, dictionary(), screenNow, children(), aroundNow, paused = paused, sending = !paused && sending())
        val request = GeminiRequest.request(apiKey, GeminiRequest.fromOpenAI(openAI, model), url)
        return client.newCall(request).execute().use { response ->
            val body = response.body?.string()
            body?.let { GeminiRequest.usage(it) }?.let { (i, o) -> onUsage?.invoke(model, i, o) }
            problem = null
            seam = Infill.Seam()
            if (!response.isSuccessful) {
                problem = "Gemini answered ${response.code}" + (ClaudeCleanupRequest.errorMessage(body)?.let { ": $it" } ?: "")
                return null to passing(response.code)
            }
            body?.let(GeminiRequest::unfinished)?.let { why ->
                problem = "Gemini's reply was cut short ($why)"; notUsed(body); return null to false
            }
            val reply = body?.let(GeminiRequest::text)
            val parsed = reply?.let { ClaudeCleanupRequest.cleanedReply(it, cleaned, raw, aroundNow) }
                ?.let { ClaudeCleanupRequest.keepSpoken(it, cleaned, raw, screenNow, aroundNow, service) }
                ?.let { ClaudeCleanupRequest.restoreCleaned(it, cleaned, raw, service) }
            val rejected = parsed?.let { ClaudeCleanupRequest.rejection(it, cleaned, raw, service) }
            when {
                parsed == null -> { problem = "Gemini's reply wasn't the cleaned text"; notUsed(body); null to true }
                rejected != null -> { problem = rejected; notUsed(body); null to true }
                else -> parsed.also { if (aroundNow != null) seam = Infill.seam(reply) } to false
            }
        }
    }

    private fun notUsed(body: String?) = com.ryderdavid.voicebar.AppLog.log("cleanup",
        "Gemini's reply, not used (status=${body?.let { GeminiRequest.status(it) } ?: "?"}): " +
            com.ryderdavid.voicebar.AppLog.excerpt(body?.let { GeminiRequest.text(it) }, 160))
}
