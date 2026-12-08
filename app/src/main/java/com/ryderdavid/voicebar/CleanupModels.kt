package com.ryderdavid.voicebar

import android.content.Context
import com.ryderdavid.voicebar.voice.ClaudeCleanupRequest
import com.ryderdavid.voicebar.voice.GeminiRequest
import com.ryderdavid.voicebar.voice.OpenAICleanupRequest
import com.ryderdavid.voicebar.voice.OpenRouterRequest
import com.ryderdavid.voicebar.voice.Secrets
import com.ryderdavid.voicebar.voice.TranslatedApi

/**
 * The cleanup models: Claude Haiku 5.5 (Claude key), GPT-6 Luna (OpenAI key), Gemini 3.5 Flash-Lite
 * (Gemini key) and OpenRouter (OpenRouter key; any model it hosts, named in [openRouterModel]). The
 * one chosen (Haiku unless changed) when its key is saved, else the first with a key.
 */
object CleanupModels {
    const val HAIKU = ClaudeCleanupRequest.DEFAULT_MODEL
    const val LUNA = OpenAICleanupRequest.LUNA
    const val FLASH_LITE = GeminiRequest.FLASH_LITE
    /** The picker's id for OpenRouter: the model it runs is [openRouterModel], not this. */
    const val OPENROUTER = "openrouter"
    val IDS = listOf(HAIKU, LUNA, FLASH_LITE, OPENROUTER)

    /** What the OpenRouter model is until one is typed in: the first suggestion. */
    val OPENROUTER_DEFAULT get() = OPENROUTER_SUGGESTIONS.first()

    /**
     * OpenRouter models to try first, fastest bets first: cheap, quick to answer, and not made to
     * think hard. A guess from OpenRouter's lists (hosts, sizes, prices), not a measurement.
     */
    val OPENROUTER_SUGGESTIONS = listOf(
        "qwen/qwen3.8-27b",
        "google/gemma-4-26b-a4b-it",
        "deepseek/deepseek-v4.1-flash",
        "qwen/qwen4-35b-a3b",
        "nvidia/nemotron-3.5-lightning",
        "mistralai/mistral-small-2603",
        "google/gemma-4-31b-it",
    )

    enum class Provider { ANTHROPIC, OPENAI, GOOGLE, OPENROUTER }

    /** [model] is what the request names; [id] is the picker's entry ([IDS]), which differs for OpenRouter. */
    data class Choice(val model: String, val provider: Provider, val key: String, val id: String = model)

    fun provider(id: String) = when {
        id == OPENROUTER -> Provider.OPENROUTER
        id.startsWith("gpt-") -> Provider.OPENAI
        id.startsWith("gemini-") -> Provider.GOOGLE
        else -> Provider.ANTHROPIC
    }

    fun keyName(id: String) = when (provider(id)) {
        Provider.OPENAI -> Secrets.OPENAI
        Provider.GOOGLE -> Secrets.GEMINI
        Provider.OPENROUTER -> Secrets.OPENROUTER
        Provider.ANTHROPIC -> Secrets.ANTHROPIC
    }

    /** How a provider that isn't OpenAI's or Anthropic's is asked, or null for those two. */
    fun api(provider: Provider): TranslatedApi? = when (provider) {
        Provider.GOOGLE -> GeminiRequest
        Provider.OPENROUTER -> OpenRouterRequest
        else -> null
    }

    /** The OpenRouter model to use: the one typed in, else the first suggestion. */
    fun openRouterModel(context: Context): String =
        Prefs.get(context).getString(Prefs.OPENROUTER_MODEL, null)?.trim()?.takeIf { it.isNotEmpty() } ?: OPENROUTER_DEFAULT

    /** The model the user picked (one of [IDS]; Hydrogen, tried briefly, is now Flash-Lite; anything older counts as Haiku). */
    fun chosen(context: Context): String {
        val saved = Prefs.get(context).getString(Prefs.CLEANUP_MODEL, null)
        return if (saved == "gemini-4-hydrogen") FLASH_LITE else saved?.takeIf { it in IDS } ?: HAIKU
    }

    /** What cleanup will actually use now, given the keys there are; null with no key for either. */
    fun resolve(context: Context): Choice? {
        val want = chosen(context)
        for (id in listOf(want) + IDS.filter { it != want }) {
            val key = Secrets.get(context, keyName(id))?.takeIf { it.isNotBlank() } ?: continue
            return Choice(if (id == OPENROUTER) openRouterModel(context) else id, provider(id), key, id)
        }
        return null
    }

    fun available(context: Context, id: String) = Secrets.has(context, keyName(id))

    fun label(context: Context, id: String): String = when (id) {
        LUNA -> context.getString(R.string.model_luna)
        FLASH_LITE -> context.getString(R.string.model_flashlite)
        OPENROUTER -> context.getString(R.string.model_openrouter, openRouterModel(context))
        else -> context.getString(R.string.model_haiku)
    }

    fun detail(context: Context, id: String): String = context.getString(when (id) {
        LUNA -> R.string.model_luna_detail
        FLASH_LITE -> R.string.model_flashlite_detail
        OPENROUTER -> R.string.model_openrouter_detail
        else -> R.string.model_haiku_detail
    })

    /** What the dropdown says under a model whose key isn't saved. */
    fun needsKey(id: String): Int = when (provider(id)) {
        Provider.OPENAI -> R.string.model_needs_openai
        Provider.GOOGLE -> R.string.model_needs_gemini
        Provider.OPENROUTER -> R.string.model_needs_openrouter
        Provider.ANTHROPIC -> R.string.model_needs_claude
    }
}
