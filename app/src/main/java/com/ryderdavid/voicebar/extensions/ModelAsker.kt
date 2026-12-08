package com.ryderdavid.voicebar.extensions

import android.content.Context
import com.ryderdavid.voicebar.AppLog
import com.ryderdavid.voicebar.CleanupModels
import com.ryderdavid.voicebar.voice.OpenAICleanupRequest
import com.ryderdavid.voicebar.voice.Secrets
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * An extension's question, put to Luna or Haiku with the keys saved for cleanup: no reasoning, a few
 * words back, at most [Lookups.WAIT_MS]. The wanted model when its key is saved, else the other.
 */
class ModelAsker(private val context: Context, client: OkHttpClient, private val onUsage: (String, Long, Long) -> Unit) : Lookups.Asker {
    private val http = client.newBuilder().callTimeout(Lookups.WAIT_MS, TimeUnit.MILLISECONDS).build()

    override fun ask(model: String, question: String): String? {
        val choice = choose(model) ?: run { AppLog.log("ext", "no model key saved: can't ask"); return null }
        val other = CleanupModels.api(choice.provider)
        val openAI = other != null || choice.provider == CleanupModels.Provider.OPENAI
        val body = if (openAI) JSONObject()
            .put("model", choice.model)
            .put("instructions", SYSTEM)
            .put("input", question)
            .put("reasoning", JSONObject().put("effort", "none"))
            .put("max_output_tokens", 40)
            .put("store", false)
        else JSONObject()
            .put("model", choice.model)
            .put("max_tokens", 40)
            .put("system", SYSTEM)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", question)))
            .apply { if (choice.model.startsWith("claude-haiku-5")) put("thinking", JSONObject().put("type", "disabled")) }
        val request = if (other != null) other.requestFor(choice.key, body.toString(), choice.model)
        else Request.Builder().apply {
            if (openAI) url("https://api.openai.com/v1/responses").header("Authorization", "Bearer ${choice.key}")
            else url("https://api.anthropic.com/v1/messages").header("x-api-key", choice.key).header("anthropic-version", "2023-06-01")
        }.post(body.toString().toRequestBody("application/json".toMediaType())).build()
        return runCatching {
            http.newCall(request).execute().use { r ->
                val text = r.body?.string() ?: return@use null
                (if (other != null) other.usage(text) else usage(text))?.let { (i, o) -> onUsage(choice.model, i, o) }
                if (!r.isSuccessful) { AppLog.log("ext", "question failed: ${r.code}"); return@use null }
                if (other != null) other.text(text) else if (openAI) OpenAICleanupRequest.text(text) else claudeText(text)
            }
        }.onFailure { AppLog.log("ext", "question failed: ${it.javaClass.simpleName}") }.getOrNull()
    }

    private fun choose(model: String): CleanupModels.Choice? {
        val want = when (model) {
            "luna" -> CleanupModels.LUNA
            "haiku" -> CleanupModels.HAIKU
            "gemini" -> CleanupModels.FLASH_LITE
            "openrouter" -> CleanupModels.OPENROUTER
            else -> CleanupModels.chosen(context)
        }
        for (m in listOf(want) + CleanupModels.IDS.filter { it != want }) {
            val key = Secrets.get(context, CleanupModels.keyName(m))?.takeIf { it.isNotBlank() } ?: continue
            return CleanupModels.Choice(if (m == CleanupModels.OPENROUTER) CleanupModels.openRouterModel(context) else m, CleanupModels.provider(m), key, m)
        }
        return null
    }

    companion object {
        const val SYSTEM = "Answer with only what is asked for, on one line, with no other words."

        /** The service a model name goes to, for the extension's page. */
        fun service(model: String) = when (model) { "luna" -> "ChatGPT (GPT-6 Luna)"; "haiku" -> "Claude (Haiku)"; "gemini" -> "Gemini (3.5 Flash-Lite)"; "openrouter" -> "OpenRouter"; else -> "your cleanup model" }

        private fun claudeText(response: String): String? = runCatching {
            val blocks = JSONObject(response).getJSONArray("content")
            (0 until blocks.length()).mapNotNull { blocks.optJSONObject(it) }.filter { it.optString("type") == "text" }.joinToString("") { it.optString("text") }
        }.getOrNull()?.ifBlank { null }

        private fun usage(response: String): Pair<Long, Long>? = runCatching {
            val u = JSONObject(response).getJSONObject("usage")
            u.optLong("input_tokens") to u.optLong("output_tokens")
        }.getOrNull()
    }
}
