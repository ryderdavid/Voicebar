package com.ryderdavid.voicebar

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class ProviderIconsTest {
    private fun choice(provider: CleanupModels.Provider, model: String) = CleanupModels.Choice(model, provider, "k")

    @Test fun eachMakersModelShowsItsOwnMark() {
        assertEquals(R.drawable.ic_ai_claude, ProviderIcons.of(choice(CleanupModels.Provider.ANTHROPIC, CleanupModels.HAIKU)))
        assertEquals(R.drawable.ic_ai_openai, ProviderIcons.of(choice(CleanupModels.Provider.OPENAI, CleanupModels.LUNA)))
        assertEquals(R.drawable.ic_ai_gemini, ProviderIcons.of(choice(CleanupModels.Provider.GOOGLE, CleanupModels.FLASH_LITE)))
    }

    @Test fun anOpenRouterModelShowsItsMakersMarkAndAnUnknownOneOpenRouters() {
        fun icon(slug: String) = ProviderIcons.of(choice(CleanupModels.Provider.OPENROUTER, slug))
        assertEquals(R.drawable.ic_ai_qwen, icon("qwen/qwen3.8-27b"))
        assertEquals(R.drawable.ic_ai_mistral, icon("mistralai/mistral-small-2603"))
        assertEquals(R.drawable.ic_ai_nvidia, icon("nvidia/nemotron-3.5-lightning"))
        assertEquals(R.drawable.ic_ai_deepseek, icon("deepseek/deepseek-v4.1-flash"))
        assertEquals(R.drawable.ic_ai_gemini, icon("google/gemma-4-26b-a4b-it"))
        assertEquals(R.drawable.ic_ai_openrouter, icon("somenewlab/some-model"))
        assertEquals(R.drawable.ic_ai_openrouter, icon("model-without-a-vendor"))
        for (slug in CleanupModels.OPENROUTER_SUGGESTIONS) assertNotEquals(R.drawable.ic_ai_openrouter, icon(slug), slug)
    }

    @Test fun cleanupOnThePhoneShowsGoogleAndNoModelIsTheSameAsLocal() {
        assertEquals(ProviderIcons.LOCAL, ProviderIcons.of(null))
        assertEquals(ProviderIcons.LOCAL, ProviderIcons.of(choice(CleanupModels.Provider.OPENAI, CleanupModels.LUNA), local = true))
    }
}
