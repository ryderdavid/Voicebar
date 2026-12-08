package com.ryderdavid.voicebar.voice

import com.ryderdavid.voicebar.CleanupModels
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class OpenRouterCleanerTest {
    private fun server(vararg replies: MockResponse) = MockWebServer().apply { replies.forEach { enqueue(it) }; start() }

    @Test fun anyModelGetsLunasInstructionsAsChatMessagesWithMinimalReasoningAndFastPrivateRouting() {
        val s = server(MockResponse().setBody("""{"choices":[{"finish_reason":"stop","message":{"role":"assistant","content":"<text>Why is Podcasts the only option for Create?</text>"}}],"usage":{"prompt_tokens":900,"completion_tokens":100}}"""))
        var billed: Triple<String, Long, Long>? = null
        val c = OpenRouterCleaner("k", "qwen/qwen3.8-27b", OkHttpClient(), s.url("/api/v1/chat/completions").toString()) { m, i, o -> billed = Triple(m, i, o) }
        val out = c.clean("why is create the only option for or sorry why is podcasts the only option for create")
        val req = s.takeRequest(); s.shutdown()
        assertEquals("/api/v1/chat/completions", req.path)
        assertEquals("Bearer k", req.getHeader("Authorization"))
        val body = JSONObject(req.body.readUtf8())
        assertEquals("qwen/qwen3.8-27b", body.getString("model"))
        val messages = body.getJSONArray("messages")
        assertEquals("system", messages.getJSONObject(0).getString("role"))
        assertTrue(messages.getJSONObject(0).getString("content").contains("Apply the speaker's spoken corrections"))
        assertEquals("user", messages.getJSONObject(1).getString("role"))
        assertTrue(messages.getJSONObject(1).getString("content").contains("<transcript>"))
        assertEquals("minimal", body.getJSONObject("reasoning").getString("effort"))
        assertEquals("latency", body.getJSONObject("provider").getString("sort"))
        assertEquals("deny", body.getJSONObject("provider").getString("data_collection"))
        assertTrue(body.getInt("max_tokens") > OpenRouterRequest.THINKING_ROOM)
        assertFalse(body.has("instructions") || body.has("input") || body.has("temperature"))
        assertEquals("Why is Podcasts the only option for Create?", out)
        assertEquals(Triple("qwen/qwen3.8-27b", 900L, 100L), billed)
    }

    @Test fun aReplyCutOffAtTheLimitIsNeverTyped() {
        val s = server(MockResponse().setBody("""{"choices":[{"finish_reason":"length","message":{"content":"<text>Half a sen"}}]}"""))
        val c = OpenRouterCleaner("k", "vendor/m", OkHttpClient(), s.url("/api/v1/chat/completions").toString())
        assertNull(c.clean("half a sentence that runs on"))
        s.shutdown()
        assertTrue(c.problem!!.contains("cut short"))
    }

    @Test fun openRoutersErrorMessageIsShown() {
        val s = server(MockResponse().setResponseCode(404).setBody("""{"error":{"code":404,"message":"No endpoints found matching your data policy."}}"""))
        val c = OpenRouterCleaner("k", "vendor/m", OkHttpClient(), s.url("/api/v1/chat/completions").toString())
        assertNull(c.clean("hello there"))
        s.shutdown()
        assertEquals("OpenRouter answered 404: No endpoints found matching your data policy.", c.problem)
    }

    @Test fun theSendFinderBodyKeepsItsTextAndDropsTheScreenshot() {
        val openAI = """{"model":"gpt-6-luna","instructions":"Pick Send.","input":[{"role":"user","content":[{"type":"input_image","image_url":"data:image/jpeg;base64,AAAA"},{"type":"input_text","text":"1. Send\n2. Attach"}]}],"max_output_tokens":30}"""
        val body = JSONObject(OpenRouterRequest.fromOpenAI(openAI, "vendor/m"))
        assertEquals("Pick Send.", body.getJSONArray("messages").getJSONObject(0).getString("content"))
        assertEquals("1. Send\n2. Attach", body.getJSONArray("messages").getJSONObject(1).getString("content"))
        assertEquals(30 + OpenRouterRequest.THINKING_ROOM, body.getInt("max_tokens"))
    }

    @Test fun openRouterIsAFourthCleanupModelOnItsOwnKeyAndItsSuggestionsArePriced() {
        assertTrue(CleanupModels.OPENROUTER in CleanupModels.IDS)
        assertEquals(CleanupModels.Provider.OPENROUTER, CleanupModels.provider(CleanupModels.OPENROUTER))
        assertEquals(Secrets.OPENROUTER, CleanupModels.keyName(CleanupModels.OPENROUTER))
        assertEquals(OpenRouterRequest, CleanupModels.api(CleanupModels.Provider.OPENROUTER))
        assertNull(CleanupModels.api(CleanupModels.Provider.ANTHROPIC))
        for (slug in CleanupModels.OPENROUTER_SUGGESTIONS) assertTrue(Pricing.claude(slug) != null, slug)
    }
}
