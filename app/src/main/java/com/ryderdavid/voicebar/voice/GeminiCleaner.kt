package com.ryderdavid.voicebar.voice

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/**
 * Gemini 3.5 Flash-Lite through Google's Interactions API (POST /v1beta/interactions, key in
 * x-goog-api-key), translated from an OpenAI Responses body ([TranslatedApi]). Thinking is "minimal",
 * Flash-Lite's default and its fastest; temperature is left out, as Google asks for Gemini 3 and later.
 */
object GeminiRequest : TranslatedApi {
    const val FLASH_LITE = "gemini-3.5-flash-lite"
    const val URL = "https://generativelanguage.googleapis.com/v1beta/interactions"
    const val THINKING = "minimal"
    /** max_output_tokens counts thinking too: this much on top of what the reply itself needs. */
    const val THINKING_ROOM = 512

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
        out.put("input", openAIInputText(o.opt("input")))
        val max = o.optInt("max_output_tokens", 1024)
        out.put("generation_config", JSONObject().put("thinking_level", THINKING).put("max_output_tokens", max + THINKING_ROOM))
        out.put("store", false)
        return out.toString()
    }

    override val service = "Gemini"

    override fun requestFor(apiKey: String, openAI: String, model: String, url: String?): Request =
        request(apiKey, fromOpenAI(openAI, model), url ?: URL)

    /** The reply's text: every text item of the model_output steps (thought steps skipped). */
    override fun text(response: String): String? = runCatching {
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

    override fun status(response: String): String? = runCatching { JSONObject(response).optString("status").ifBlank { null } }.getOrNull()

    /** Why the reply is unfinished (incomplete, failed…), or null when it completed or doesn't say. */
    override fun unfinished(response: String): String? = status(response)?.takeUnless { it == "completed" }

    /** Input and output tokens; thinking is billed as output, so it's counted there. */
    override fun usage(response: String): Pair<Long, Long>? = runCatching {
        val u = JSONObject(response).getJSONObject("usage")
        u.optLong("total_input_tokens") to (u.optLong("total_output_tokens") + u.optLong("total_thought_tokens"))
    }.getOrNull()
}

/** Cleanup with Gemini 3.5 Flash-Lite: the same instructions, reply format and checks as Luna's ([OpenAICleaner]). */
class GeminiCleaner(
    apiKey: String,
    model: String,
    client: OkHttpClient,
    url: String = GeminiRequest.URL,
    dictionary: () -> String = { "" },
    screen: () -> String = { "" },
    children: () -> Boolean = { false },
    around: () -> Around? = { null },
    sending: () -> Boolean = { false },
    onUsage: ((model: String, input: Long, output: Long) -> Unit)? = null,
) : TranslatedCleaner(GeminiRequest, apiKey, model, client, url, dictionary, screen, children, around, sending, onUsage)
