package com.ryderdavid.voicebar

import android.content.Context
import com.ryderdavid.voicebar.voice.ClaudeCleanupRequest
import com.ryderdavid.voicebar.voice.GeminiRequest
import com.ryderdavid.voicebar.voice.OpenAICleanupRequest
import com.ryderdavid.voicebar.voice.Secrets

/**
 * The cleanup models: Claude Haiku 5.5 (Claude key), GPT-6 Luna (OpenAI key) and Gemini 4 Hydrogen
 * (Gemini key). The one chosen (Haiku unless changed) when its key is saved, else the first with a key.
 */
object CleanupModels {
    const val HAIKU = ClaudeCleanupRequest.DEFAULT_MODEL
    const val LUNA = OpenAICleanupRequest.LUNA
    const val HYDROGEN = GeminiRequest.HYDROGEN
    val IDS = listOf(HAIKU, LUNA, HYDROGEN)

    enum class Provider { ANTHROPIC, OPENAI, GOOGLE }

    data class Choice(val model: String, val provider: Provider, val key: String)

    fun provider(model: String) = when {
        model.startsWith("gpt-") -> Provider.OPENAI
        model.startsWith("gemini-") -> Provider.GOOGLE
        else -> Provider.ANTHROPIC
    }

    fun keyName(model: String) = when (provider(model)) {
        Provider.OPENAI -> Secrets.OPENAI
        Provider.GOOGLE -> Secrets.GEMINI
        Provider.ANTHROPIC -> Secrets.ANTHROPIC
    }

    /** The model the user picked (one of [IDS]; anything older counts as Haiku). */
    fun chosen(context: Context): String =
        Prefs.get(context).getString(Prefs.CLEANUP_MODEL, null)?.takeIf { it in IDS } ?: HAIKU

    /** What cleanup will actually use now, given the keys there are; null with no key for either. */
    fun resolve(context: Context): Choice? {
        val want = chosen(context)
        for (m in listOf(want) + IDS.filter { it != want }) {
            val key = Secrets.get(context, keyName(m))?.takeIf { it.isNotBlank() } ?: continue
            return Choice(m, provider(m), key)
        }
        return null
    }

    fun available(context: Context, model: String) = Secrets.has(context, keyName(model))

    fun label(context: Context, id: String): String = context.getString(when (id) {
        LUNA -> R.string.model_luna
        HYDROGEN -> R.string.model_hydrogen
        else -> R.string.model_haiku
    })

    fun detail(context: Context, id: String): String = context.getString(when (id) {
        LUNA -> R.string.model_luna_detail
        HYDROGEN -> R.string.model_hydrogen_detail
        else -> R.string.model_haiku_detail
    })

    /** What the dropdown says under a model whose key isn't saved. */
    fun needsKey(id: String): Int = when (provider(id)) {
        Provider.OPENAI -> R.string.model_needs_openai
        Provider.GOOGLE -> R.string.model_needs_gemini
        Provider.ANTHROPIC -> R.string.model_needs_claude
    }
}
