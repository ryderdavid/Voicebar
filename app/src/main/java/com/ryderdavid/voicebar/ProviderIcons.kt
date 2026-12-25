package com.ryderdavid.voicebar

import androidx.annotation.DrawableRes

/**
 * One-colour silhouettes of the logos of whoever makes the model doing the cleanup, shown next to
 * "Polishing…". Marks from the LobeHub icon set (MIT) in their one-colour form; the logos themselves
 * belong to their companies and are only used here to say whose model is working. Models without
 * a mark here show OpenRouter's, the way they were reached.
 */
object ProviderIcons {
    /** What the polishing pill shows now: the icon of the model of the cleanup last started, or 0 for none. */
    @Volatile var current: Int = 0

    /**
     * Who is listening now, shown at the left of the voice pill: the engine chosen when dictation
     * starts, then whichever one actually connects or takes over (Gemini → ElevenLabs → Parakeet).
     */
    @Volatile var listening: Int = 0
    @DrawableRes val ELEVENLABS = R.drawable.ic_ai_elevenlabs
    @DrawableRes val GEMINI = R.drawable.ic_ai_gemini
    /** Parakeet, NVIDIA's model, on this phone. */
    @DrawableRes val PARAKEET = R.drawable.ic_ai_nvidia

    /** Cleanup on this phone (Gemma, by Google). */
    @DrawableRes val LOCAL = R.drawable.ic_ai_gemini

    /** The icon for the model cleanup is using, or [LOCAL] when it's the one on this phone (or there's none). */
    @DrawableRes fun of(choice: CleanupModels.Choice?, local: Boolean = false): Int = when {
        local || choice == null -> LOCAL
        else -> when (choice.provider) {
            CleanupModels.Provider.ANTHROPIC -> R.drawable.ic_ai_claude
            CleanupModels.Provider.OPENAI -> R.drawable.ic_ai_openai
            CleanupModels.Provider.GOOGLE -> R.drawable.ic_ai_gemini
            CleanupModels.Provider.OPENROUTER -> forSlug(choice.model)
        }
    }

    /** Who made an OpenRouter model, from its name (vendor/model). */
    @DrawableRes fun forSlug(slug: String): Int = when (slug.substringBefore('/').lowercase()) {
        "anthropic" -> R.drawable.ic_ai_claude
        "openai" -> R.drawable.ic_ai_openai
        "google" -> R.drawable.ic_ai_gemini
        "qwen" -> R.drawable.ic_ai_qwen
        "deepseek" -> R.drawable.ic_ai_deepseek
        "mistralai" -> R.drawable.ic_ai_mistral
        "nvidia" -> R.drawable.ic_ai_nvidia
        "meta", "meta-llama" -> R.drawable.ic_ai_meta
        "tencent" -> R.drawable.ic_ai_hunyuan
        "minimax" -> R.drawable.ic_ai_minimax
        "z-ai" -> R.drawable.ic_ai_zai
        "moonshotai" -> R.drawable.ic_ai_kimi
        "cohere" -> R.drawable.ic_ai_cohere
        "liquid" -> R.drawable.ic_ai_liquid
        "upstage" -> R.drawable.ic_ai_upstage
        "stepfun" -> R.drawable.ic_ai_stepfun
        "baidu" -> R.drawable.ic_ai_baidu
        "bytedance-seed", "bytedance" -> R.drawable.ic_ai_doubao
        "amazon" -> R.drawable.ic_ai_nova
        "x-ai" -> R.drawable.ic_ai_xai
        "perplexity" -> R.drawable.ic_ai_perplexity
        "inclusionai" -> R.drawable.ic_ai_ling
        "reflection" -> R.drawable.ic_ai_reflection
        "microsoft" -> R.drawable.ic_ai_microsoft
        else -> R.drawable.ic_ai_openrouter
    }
}
