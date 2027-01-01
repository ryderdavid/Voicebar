package com.ryderdavid.voicebar.voice

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * A cleanup service that isn't OpenAI's or Anthropic's: every request is first made as OpenAI's
 * Responses body ([OpenAICleanupRequest] and the others) and translated by the service's object
 * here, so the cleanup, Send check, fix and Send finder ask the same thing whichever model is chosen.
 */
interface TranslatedApi {
    /** What the log and the problem note call it. */
    val service: String
    /** The request for an OpenAI Responses body ([openAI]) meant for [model]; [url] is only for tests. */
    fun requestFor(apiKey: String, openAI: String, model: String, url: String? = null): Request
    /** The reply's words, or null when there are none. */
    fun text(response: String): String?
    /** Why the reply is unfinished (cut off, filtered…), or null when it finished or doesn't say. */
    fun unfinished(response: String): String?
    fun status(response: String): String?
    /** Input and output tokens (thinking counted as output, as it's billed). */
    fun usage(response: String): Pair<Long, Long>?
}

/** The text of an OpenAI Responses `input`: a string as it is; a list of messages or content items, their text parts joined (images left out). */
internal fun openAIInputText(input: Any?): String = when (input) {
    is String -> input
    is JSONArray -> (0 until input.length()).mapNotNull { input.opt(it) }.joinToString("\n") { item ->
        when (item) {
            is JSONObject -> item.optJSONArray("content")?.let(::openAIInputText)
                ?: item.optString("text").takeIf { item.optString("type").let { t -> t == "input_text" || t == "text" } }.orEmpty()
            else -> item.toString()
        }
    }.trim()
    else -> ""
}

/** Cleanup through a [TranslatedApi]: the same instructions, reply format and checks as Luna's ([OpenAICleaner]). */
open class TranslatedCleaner(
    private val api: TranslatedApi,
    private val apiKey: String,
    private val model: String,
    private val client: OkHttpClient,
    private val url: String? = null,
    private val dictionary: () -> String = { "" },
    private val screen: () -> String = { "" },
    private val around: () -> Around? = { null },
    private val sending: () -> Boolean = { false },
    private val onUsage: ((model: String, input: Long, output: Long) -> Unit)? = null,
) : Cleaner {
    @Volatile final override var problem: String? = null
        private set
    @Volatile final override var seam = Infill.Seam()
        private set
    override val service get() = api.service

    override fun clean(raw: String): String? = clean("", raw)
    override fun clean(cleaned: String, raw: String): String? = run(cleaned, raw, paused = false)
    override fun cleanAtPause(cleaned: String, raw: String): String? = run(cleaned, raw, paused = true)

    private fun run(cleaned: String, raw: String, paused: Boolean): String? =
        twice(paused, service) { once(cleaned, raw, paused) }

    private fun once(cleaned: String, raw: String, paused: Boolean): Pair<String?, Boolean> {
        val aroundNow = around()
        val screenNow = screen()
        val openAI = OpenAICleanupRequest.body(cleaned, raw, model, dictionary(), screenNow, aroundNow, paused = paused, sending = !paused && sending())
        val request = api.requestFor(apiKey, openAI, model, url)
        return client.newCall(request).execute().use { response ->
            val body = response.body?.string()
            body?.let { api.usage(it) }?.let { (i, o) -> onUsage?.invoke(model, i, o) }
            problem = null
            seam = Infill.Seam()
            if (!response.isSuccessful) {
                problem = "$service answered ${response.code}" + (ClaudeCleanupRequest.errorMessage(body)?.let { ": $it" } ?: "")
                return null to passing(response.code)
            }
            body?.let(api::unfinished)?.let { why ->
                problem = "$service's reply was cut short ($why)"; notUsed(body); return null to false
            }
            val reply = body?.let(api::text)
            val parsed = reply?.let { ClaudeCleanupRequest.cleanedReply(it, cleaned, raw, aroundNow) }
                ?.let { ClaudeCleanupRequest.keepSpoken(it, cleaned, raw, screenNow, aroundNow, service) }
                ?.let { ClaudeCleanupRequest.restoreCleaned(it, cleaned, raw, service) }
            val rejected = parsed?.let { ClaudeCleanupRequest.rejection(it, cleaned, raw, service) }
            val said = if (parsed == null) ClaudeCleanupRequest.saidIfEmptied(reply, cleaned, raw, service)
                else if (rejected == null) ClaudeCleanupRequest.saidIfAdded(parsed, cleaned, raw, dictionary(), service) else null
            when {
                said != null -> said to false
                parsed == null -> { problem = "$service's reply wasn't the cleaned text"; notUsed(body); null to true }
                rejected != null -> { problem = rejected; notUsed(body); null to true }
                else -> parsed.also { if (aroundNow != null) seam = Infill.seam(reply) } to false
            }
        }
    }

    private fun notUsed(body: String?) = com.ryderdavid.voicebar.AppLog.log("cleanup",
        "$service's reply, not used (status=${body?.let { api.status(it) } ?: "?"}): " +
            com.ryderdavid.voicebar.AppLog.excerpt(body?.let { api.text(it) }, 160))
}

/**
 * OpenRouter: one key, any model it hosts (POST /api/v1/chat/completions, key as a Bearer token).
 * Reasoning is kept to "minimal" for models that think, ignored by those that don't. Requests go to
 * the fastest provider (`sort: latency`) and only to providers that don't keep or train on prompts
 * (`data_collection: deny`), since it's what someone said.
 */
object OpenRouterRequest : TranslatedApi {
    const val URL = "https://openrouter.ai/api/v1/chat/completions"
    /** max_tokens counts thinking too: this much on top of what the reply itself needs. */
    const val THINKING_ROOM = 512
    override val service = "OpenRouter"

    override fun requestFor(apiKey: String, openAI: String, model: String, url: String?): Request = Request.Builder()
        .url(url ?: URL)
        .header("Authorization", "Bearer $apiKey")
        .post(fromOpenAI(openAI, model).toRequestBody("application/json".toMediaType()))
        .build()

    /** An OpenAI Responses body ([openAI]) as a chat-completions body for [model] (text only: a screenshot is left out). */
    fun fromOpenAI(openAI: String, model: String): String {
        val o = JSONObject(openAI)
        val messages = JSONArray()
        o.optString("instructions").ifBlank { null }?.let { messages.put(JSONObject().put("role", "system").put("content", it)) }
        messages.put(JSONObject().put("role", "user").put("content", openAIInputText(o.opt("input"))))
        return JSONObject()
            .put("model", model)
            .put("messages", messages)
            .put("max_tokens", o.optInt("max_output_tokens", 1024) + THINKING_ROOM)
            .put("reasoning", JSONObject().put("effort", "minimal"))
            .put("provider", JSONObject().put("sort", "latency").put("data_collection", "deny"))
            .put("stream", false)
            .toString()
    }

    private fun choice(response: String): JSONObject? = runCatching {
        JSONObject(response).getJSONArray("choices").getJSONObject(0)
    }.getOrNull()

    override fun text(response: String): String? = choice(response)?.optJSONObject("message")?.opt("content")?.let { c ->
        when (c) {
            is String -> c
            is JSONArray -> (0 until c.length()).mapNotNull { c.optJSONObject(it) }.joinToString("") { it.optString("text") }
            else -> null
        }
    }?.ifBlank { null }

    override fun status(response: String): String? = choice(response)?.optString("finish_reason")?.ifBlank { null }

    override fun unfinished(response: String): String? = status(response)?.takeIf { it == "length" || it == "content_filter" || it == "error" }

    override fun usage(response: String): Pair<Long, Long>? = runCatching {
        val u = JSONObject(response).getJSONObject("usage")
        u.optLong("prompt_tokens") to u.optLong("completion_tokens")
    }.getOrNull()
}

class OpenRouterCleaner(
    apiKey: String,
    model: String,
    client: OkHttpClient,
    url: String? = null,
    dictionary: () -> String = { "" },
    screen: () -> String = { "" },
    around: () -> Around? = { null },
    sending: () -> Boolean = { false },
    onUsage: ((model: String, input: Long, output: Long) -> Unit)? = null,
) : TranslatedCleaner(OpenRouterRequest, apiKey, model, client, url, dictionary, screen, around, sending, onUsage)
