package com.ryderdavid.voicebar.voice

import androidx.test.core.app.ApplicationProvider
import android.content.Context
import com.ryderdavid.voicebar.CleanupModels
import com.ryderdavid.voicebar.Prefs
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.*

@RunWith(RobolectricTestRunner::class)
class CloudTypingSentenceModelTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var server: MockWebServer
    @Before fun setup() { server = MockWebServer(); server.start(); Prefs.get(context).edit().putBoolean(Prefs.CLOUD_TYPING, true).commit() }
    @After fun finish() { server.shutdown() }
    private fun model(provider: CleanupModels.Provider = CleanupModels.Provider.OPENAI, phrase: Boolean = false) = CloudTypingSentenceModel(
        phrase = phrase,
        choice = { CleanupModels.Choice(if (provider == CleanupModels.Provider.OPENAI) "gpt-6-luna" else "claude-haiku-5-5", provider, "test-only") },
        client = OkHttpClient.Builder().callTimeout(2, TimeUnit.SECONDS).build(), endpoint = { server.url("/check").toString() })
    private val edits = "<text>Work until this is solved</text>"
    private fun openai(status: String = "completed", text: String = edits) = JSONObject().put("status", status)
        .put("output", org.json.JSONArray().put(JSONObject().put("type", "message")
            .put("content", org.json.JSONArray().put(JSONObject().put("type", "output_text").put("text", text))))).toString()

    @Test fun usesSeparateMinimalPromptAndDisablesProviderStorage() {
        server.enqueue(MockResponse().setBody(openai()))
        val reply = model().check(context, "Worm until this is solved", listOf("VoiceBar")) { true }
        assertEquals(edits, reply.text); assertTrue(reply.completed)
        val request = server.takeRequest()
        val body = JSONObject(request.body.readUtf8())
        assertFalse(body.getBoolean("store")); assertEquals(TypingCleanup.SYSTEM, body.getString("instructions"))
        assertEquals(TypingCleanup.user("Worm until this is solved", listOf("VoiceBar")), body.getString("input"))
        assertFalse(body.toString().contains("screen")); assertEquals("Bearer test-only", request.getHeader("Authorization"))
    }

    @Test fun phraseUsesTheCheapModelsWithoutReasoningOrEarlierContext() {
        for (provider in CleanupModels.Provider.entries) {
            val isOpenAI = provider == CleanupModels.Provider.OPENAI
            val response = if (isOpenAI) openai(text = "keep")
            else """{"stop_reason":"end_turn","content":[{"type":"text","text":"keep"}]}"""
            server.enqueue(MockResponse().setBody(response))
            assertEquals("keep", model(provider, phrase = true)
                .check(context, "your should try", emptyList(), before = "Don't send this") { true }.text)
            val body = JSONObject(assertNotNull(server.takeRequest(2, TimeUnit.SECONDS)).body.readUtf8())
            assertFalse(body.toString().contains("Don't send this"))
            if (isOpenAI) {
                assertEquals("gpt-6-luna", body.getString("model"))
                assertEquals("none", body.getJSONObject("reasoning").getString("effort"))
                assertEquals(96, body.getInt("max_output_tokens"))
                assertEquals(TypingPhrase.SYSTEM, body.getString("instructions"))
            } else {
                assertEquals("claude-haiku-5-5", body.getString("model"))
                assertEquals("disabled", body.getJSONObject("thinking").getString("type"))
                assertEquals(96, body.getInt("max_tokens"))
                assertEquals(TypingPhrase.SYSTEM, body.getString("system"))
            }
        }
    }

    @Test fun phraseRepliesMustBeOneSafeUnambiguousEditOrKeep() {
        val phrase = "Ryder said your should try"
        assertEquals("Ryder said you should try",
            TypingPhrase.parse(phrase, """{"from":"your","to":"you"}""", emptyList())?.plan?.after)
        assertEquals("keep ignoring this",
            TypingPhrase.parse("keep ig noring this", """{"from":"ig noring","to":"ignoring"}""", emptyList())?.plan?.after)
        assertNull(TypingPhrase.parse(phrase, """{"from":"Ryder","to":"Ryan"}""", emptyList()))
        assertNull(TypingPhrase.parse(phrase, """{"from":"your","to":"you"}""", listOf("your")))
        assertNull(TypingPhrase.parse(phrase, """{"from":"said your should try","to":"reword everything"}""", emptyList()))
        assertNull(TypingPhrase.parse(phrase, """{"from":"your","to":"you"} trailing""", emptyList()))
        assertNull(TypingPhrase.parse("your word your", """{"from":"your","to":"you"}""", emptyList()))
        assertNull(assertNotNull(TypingPhrase.parse(phrase, "keep", emptyList())).plan)
    }
    @Test fun honorsConfiguredAnthropicProvider() {
        server.enqueue(MockResponse().setBody(JSONObject().put("stop_reason", "end_turn").put("content",
            org.json.JSONArray().put(JSONObject().put("type", "text").put("text", edits))).toString()))
        val reply = model(CleanupModels.Provider.ANTHROPIC).check(context, "Worm until this is solved", emptyList()) { true }
        assertEquals("Work until this is solved", TypingCleanup.parse("Worm until this is solved", reply.text!!)?.after)
        val request = server.takeRequest()
        assertEquals("test-only", request.getHeader("x-api-key"))
        val body = JSONObject(request.body.readUtf8())
        assertFalse(body.has("temperature"), "Haiku 5.5 rejects temperature=0 with HTTP 400")
        assertFalse(body.has("top_p")); assertFalse(body.has("top_k"))
        assertEquals("low", body.getJSONObject("output_config").getString("effort"), "the lowest effort")
        assertEquals("adaptive", body.getJSONObject("thinking").getString("type"), "a sentence thinks, at low effort")
        assertTrue(body.getInt("max_tokens") >= 4096)
        assertFalse(body.getJSONObject("output_config").has("format"), "return cleaned text, not edit-list JSON")
        assertEquals(TypingCleanup.SYSTEM, body.getString("system"))

    }
    @Test fun productionUsesTerraForPhraseAndSentenceTypingEvenWhenDictationUsesClaude() {
        Secrets.allowPlaintextForTests = true
        try {
            assertTrue(Secrets.put(context, Secrets.ANTHROPIC, "test-anthropic"))
            assertTrue(Secrets.put(context, Secrets.OPENAI, "test-openai"))
            assertEquals("gpt-6.1-terra", CloudTypingSentenceModel.configuredModel(context, phrase = true)?.model)
            Prefs.get(context).edit().putString(Prefs.CLEANUP_MODEL, CleanupModels.HAIKU).commit()
            assertEquals(CleanupModels.Provider.ANTHROPIC, CleanupModels.resolve(context)?.provider)
            server.enqueue(MockResponse().setBody(openai()))
            val reply = CloudTypingSentenceModel(endpoint = { server.url("/v1/responses").toString() })
                .check(context, "Worm until this is solved", emptyList()) { true }
            assertEquals(edits, reply.text)
            val request = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
            assertEquals("Bearer test-openai", request.getHeader("Authorization"))
            val body = JSONObject(request.body.readUtf8())
            assertEquals("gpt-6.1-terra", body.getString("model"))
            assertEquals("medium", body.getJSONObject("reasoning").getString("effort"))
            assertFalse(body.getBoolean("store"))
            server.enqueue(MockResponse().setBody(openai(text = "keep")))
            assertEquals("keep", CloudTypingSentenceModel(phrase = true,
                endpoint = { server.url("/v1/responses").toString() })
                .check(context, "your should try", emptyList()) { true }.text)
            val phraseBody = JSONObject(assertNotNull(server.takeRequest(2, TimeUnit.SECONDS)).body.readUtf8())
            assertEquals("gpt-6.1-terra", phraseBody.getString("model"))
            assertEquals("none", phraseBody.getJSONObject("reasoning").getString("effort"))
            assertFalse(phraseBody.getBoolean("store"))
        } finally {
            Secrets.put(context, Secrets.ANTHROPIC, null); Secrets.put(context, Secrets.OPENAI, null)
            Secrets.allowPlaintextForTests = false
        }
    }
    @Test fun onlyAnAnthropicKeyChecksTypingWithHaiku() {
        Secrets.allowPlaintextForTests = true
        try {
            assertTrue(Secrets.put(context, Secrets.ANTHROPIC, "test-anthropic"))
            val choice = assertNotNull(CloudTypingSentenceModel.configuredModel(context))
            assertEquals("claude-haiku-5-5", choice.model, "sentences: Haiku, not Opus")
            assertEquals("claude-haiku-5-5", CloudTypingSentenceModel.configuredModel(context, phrase = true)?.model)
            assertEquals(CleanupModels.Provider.ANTHROPIC, choice.provider)
        } finally {
            Secrets.put(context, Secrets.ANTHROPIC, null)
            Secrets.allowPlaintextForTests = false
        }
    }
    @Test fun anthropicThinkingBlocksAreNotEditsAndTruncationIsNeverApplied() {
        val body = JSONObject().put("stop_reason", "end_turn").put("content", org.json.JSONArray()
            .put(JSONObject().put("type", "thinking").put("thinking", "private reasoning"))
            .put(JSONObject().put("type", "text").put("text", edits)))
        server.enqueue(MockResponse().setBody(body.toString()))
        assertEquals(edits, model(CleanupModels.Provider.ANTHROPIC).check(context, "Worm until this is solved", emptyList()) { true }.text)
        server.enqueue(MockResponse().setBody(body.put("stop_reason", "max_tokens").toString()))
        val truncated = model(CleanupModels.Provider.ANTHROPIC).check(context, "Worm until this is solved", emptyList()) { true }
        assertFalse(truncated.completed); assertNull(truncated.text)
    }
    @Test fun disabledOrCancelledChecksMakeNoRequest() {
        val m = model()
        assertFalse(m.check(context, "Some typed text", emptyList()) { false }.completed)
        Prefs.get(context).edit().putBoolean(Prefs.CLOUD_TYPING, false).commit()
        assertFalse(m.check(context, "Some typed text", emptyList()) { true }.completed)
        assertEquals(0, server.requestCount)
    }
    @Test fun incompleteResponsesAndRateLimitsCannotApplyOrQueueRetries() {
        server.enqueue(MockResponse().setBody(openai("incomplete")))
        assertFalse(model().check(context, "Some typed text", emptyList()) { true }.completed)
        server.enqueue(MockResponse().setResponseCode(429))
        val m = model()
        assertFalse(m.check(context, "Some typed text", emptyList()) { true }.completed)
        assertFalse(m.check(context, "More typed text", emptyList()) { true }.completed)
        assertEquals(2, server.requestCount)
    }
    @Test fun continuedTypingCancelsAnOutstandingNetworkRequest() {
        server.enqueue(MockResponse().setBody(openai()).setBodyDelay(1, TimeUnit.SECONDS))
        val active = AtomicBoolean(true)
        val work = Executors.newSingleThreadExecutor()
        try {
            val job = work.submit<TypingSentenceModel.Reply> { model().check(context, "Some typed text", emptyList(), active = active::get) }
            assertNotNull(server.takeRequest(1, TimeUnit.SECONDS))
            active.set(false)
            assertFalse(job.get(500, TimeUnit.MILLISECONDS).completed)
        } finally { work.shutdownNow() }
    }
}
