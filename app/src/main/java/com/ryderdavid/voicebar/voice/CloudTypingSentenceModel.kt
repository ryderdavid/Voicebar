package com.ryderdavid.voicebar.voice

import android.content.Context
import com.ryderdavid.voicebar.AppLog
import com.ryderdavid.voicebar.CleanupModels
import com.ryderdavid.voicebar.CleanupModels.Provider
import com.ryderdavid.voicebar.Prefs
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Uses the user's existing provider credentials; never sends screen context or logs typed text. */
class CloudTypingSentenceModel(
    private val phrase: Boolean = false,
    private val choice: (Context) -> CleanupModels.Choice? = { configuredModel(it, phrase) },
    private val client: OkHttpClient = OkHttpClient.Builder()
        .callTimeout(if (phrase) 3_000 else 12_000, TimeUnit.MILLISECONDS).build(),
    private val endpoint: ((CleanupModels.Provider) -> String)? = null,
    /** Claude's effort for the check (how long it thinks): chosen by measured speed and catches (openspec space-slips, model-eval.md). */
    private val effort: String = ANTHROPIC_EFFORT,
    /** Whether Claude thinks before a sentence's answer (phrases never do). */
    private val think: Boolean = true,
    /**
     * voicebar-bw3: for the cleanup key, asked for by a tap rather than the "Clean up typing" switch,
     * so only a key is needed; a failure doesn't hold off the next tap.
     */
    private val manual: Boolean = false,
) : TypingSentenceModel {
    @Volatile private var retryAt = 0L
    override fun available(context: Context) =
        if (manual) choice(context) != null else Prefs.get(context).getBoolean(Prefs.CLOUD_TYPING, Prefs.DEFAULT_CLOUD_TYPING)
    override fun remote(context: Context) = true

    override fun check(context: Context, text: String, preserved: Collection<String>, before: String, active: () -> Boolean): TypingSentenceModel.Reply {
        fun enabled() = active() && available(context)
        if (!enabled() || text.length > TypingCleanup.MAX_INPUT || android.os.SystemClock.uptimeMillis() < retryAt)
            return TypingSentenceModel.Reply(null, false)
        val selected = choice(context) ?: return TypingSentenceModel.Reply(null, false)
        val started = android.os.SystemClock.uptimeMillis()
        val openai = selected.provider == CleanupModels.Provider.OPENAI
        val system = if (phrase) TypingPhrase.SYSTEM else TypingCleanup.system()
        val input = TypingCleanup.user(text, preserved, if (phrase) "" else before)
        val body = if (openai) JSONObject().put("model", selected.model)
            .put("instructions", system).put("input", input)
            .put("reasoning", JSONObject().put("effort", if (phrase) "none" else "medium"))
            .put("max_output_tokens", if (phrase) 96 else 2048).put("store", false)
        // Claude: Haiku at the lowest effort (never Opus); sentences think a little, phrases not at all
        // (a phrase's 96-token reply has no room for thinking)
        else JSONObject().put("model", selected.model).put("max_tokens", if (phrase) 96 else 4096)
            .put("thinking", JSONObject().put("type", if (phrase || !think) "disabled" else "adaptive"))
            .put("output_config", JSONObject().put("effort", effort))
            .put("system", system)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", input)))
        val url = endpoint?.invoke(selected.provider) ?: if (openai) "https://api.openai.com/v1/responses" else "https://api.anthropic.com/v1/messages"
        val request = Request.Builder().url(url).apply {
            if (openai) header("Authorization", "Bearer ${selected.key}")
            else { header("x-api-key", selected.key); header("anthropic-version", "2023-06-01") }
        }.post(body.toString().toRequestBody("application/json".toMediaType())).build()
        if (!enabled()) return TypingSentenceModel.Reply(null, false)
        val call = client.newCall(request)
        val done = CountDownLatch(1)
        var responseText: String? = null
        var status = 0
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { done.countDown() }
            override fun onResponse(call: Call, response: Response) {
                try {
                    response.use {
                        status = it.code
                        if (it.isSuccessful) responseText = it.body?.source()?.let { source ->
                            source.request(64 * 1024L + 1)
                            if (source.buffer.size <= 64 * 1024L) source.readUtf8() else null
                        }
                    }
                } catch (_: IOException) { responseText = null }
                finally { done.countDown() }
            }
        })
        try {
            while (!done.await(50, TimeUnit.MILLISECONDS)) if (!enabled()) return TypingSentenceModel.Reply(null, false)
            if (!enabled()) return TypingSentenceModel.Reply(null, false)
            val raw = responseText
            val elapsed = android.os.SystemClock.uptimeMillis() - started
            if (status !in 200..299 || raw == null) {
                android.util.Log.i("VoicebarSemantic", "kind=${if (phrase) "phrase" else "sentence"} model=${selected.model} ms=$elapsed http=$status completed=false")
                AppLog.log("keys", "typing ${if (phrase) "phrase" else "sentence"} (${selected.model}) failed after $elapsed ms (HTTP $status)")
                if (!manual) retryAt = android.os.SystemClock.uptimeMillis() + if (status == 429) 30_000L else 5000L
                return TypingSentenceModel.Reply(null, false)
            }
            val parsed = runCatching {
                if (openai) OpenAICleanupRequest.text(raw).takeIf { JSONObject(raw).optString("status") == "completed" }
                else {
                    val json = JSONObject(raw)
                    if (json.optString("stop_reason") != "end_turn") null
                    else json.getJSONArray("content").let { a -> (0 until a.length()).mapNotNull { i ->
                        a.optJSONObject(i)?.takeIf { it.optString("type") == "text" }?.optString("text")
                    }.joinToString("") }
                }
            }.getOrNull()
            android.util.Log.i("VoicebarSemantic", "kind=${if (phrase) "phrase" else "sentence"} model=${selected.model} ms=$elapsed http=$status completed=${!parsed.isNullOrBlank()}")
            AppLog.log("keys", "typing ${if (phrase) "phrase" else "sentence"} (${selected.model}) answered in $elapsed ms")
            return TypingSentenceModel.Reply(parsed, !parsed.isNullOrBlank())
        } finally { call.cancel() }
    }

    companion object {
        /** With only an Anthropic key: Haiku for sentences too, never Opus (it took ~7 s a sentence; voicebar-sfd). */
        const val ANTHROPIC_MODEL = "claude-haiku-5-5"
        /** The lowest effort; sentences think at it, phrases don't think. */
        const val ANTHROPIC_EFFORT = "low"
        const val OPENAI_MODEL = "gpt-6.1-terra"

        /** Typing uses Terra with an OpenAI key, else Haiku, independently of the dictation cleanup model. */
        internal fun configuredModel(context: Context, phrase: Boolean = false): CleanupModels.Choice? =
            Secrets.get(context, Secrets.OPENAI)?.takeIf { it.isNotBlank() }
                ?.let { CleanupModels.Choice(OPENAI_MODEL, Provider.OPENAI, it) }
                ?: Secrets.get(context, Secrets.ANTHROPIC)?.takeIf { it.isNotBlank() }
                    ?.let { CleanupModels.Choice(if (phrase) CleanupModels.HAIKU else ANTHROPIC_MODEL, Provider.ANTHROPIC, it) }
    }
}
