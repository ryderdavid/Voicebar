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
class GeminiCleanerTest {
    private fun server(vararg replies: MockResponse) = MockWebServer().apply { replies.forEach { enqueue(it) }; start() }

    @Test fun flashLiteGetsLunasInstructionsWithMinimalThinkingAndOnlyTheModelOutputIsTyped() {
        val s = server(MockResponse().setBody("""{"status":"completed","steps":[{"type":"thought","content":[{"type":"text","text":"thinking"}]},{"type":"model_output","content":[{"type":"text","text":"<text>Why is Podcasts the only option for Create?</text>"}]}],"usage":{"total_input_tokens":900,"total_output_tokens":40,"total_thought_tokens":60}}"""))
        var billed: Triple<String, Long, Long>? = null
        val c = GeminiCleaner("k", GeminiRequest.FLASH_LITE, OkHttpClient(), s.url("/v1beta/interactions").toString()) { m, i, o -> billed = Triple(m, i, o) }
        val out = c.clean("why is create the only option for or sorry why is podcasts the only option for create")
        val req = s.takeRequest(); s.shutdown()
        assertEquals("/v1beta/interactions", req.path)
        assertEquals("k", req.getHeader("x-goog-api-key"))
        val body = JSONObject(req.body.readUtf8())
        assertEquals("gemini-3.5-flash-lite", body.getString("model"))
        assertTrue(body.getString("system_instruction").contains("Apply the speaker's spoken corrections"))
        assertTrue(body.getString("input").contains("<transcript>"))
        assertEquals("minimal", body.getJSONObject("generation_config").getString("thinking_level"))
        assertTrue(body.getJSONObject("generation_config").getInt("max_output_tokens") > 512)
        assertFalse(body.getBoolean("store"))
        assertFalse(body.has("temperature") || body.has("reasoning") || body.has("instructions"))
        assertEquals("Why is Podcasts the only option for Create?", out)
        // thinking is billed as output
        assertEquals(Triple("gemini-3.5-flash-lite", 900L, 100L), billed)
    }

    @Test fun anIncompleteReplyIsNeverTyped() {
        val s = server(MockResponse().setBody("""{"status":"incomplete","steps":[{"type":"model_output","content":[{"type":"text","text":"<text>Half a sen"}]}]}"""))
        val c = GeminiCleaner("k", GeminiRequest.FLASH_LITE, OkHttpClient(), s.url("/v1beta/interactions").toString())
        assertNull(c.clean("half a sentence that runs on"))
        s.shutdown()
        assertTrue(c.problem!!.contains("cut short"))
    }

    private fun says(text: String) = MockResponse().setBody(JSONObject().put("status", "completed").put("steps", org.json.JSONArray().put(
        JSONObject().put("type", "model_output").put("content", org.json.JSONArray().put(JSONObject().put("type", "text").put("text", text))))).toString())

    @Test fun anEmptyReplyToAFewWordsTypesThemAsSaidAfterOneRequest() {
        val s = server(says("<text></text>\n<remove_before>every day</remove_before>"), says("<text>Not asked for.</text>"))
        val c = GeminiCleaner("k", GeminiRequest.FLASH_LITE, OkHttpClient(), s.url("/").toString(), around = { Around("It updates every day", "") })
        assertEquals("on the phone", c.clean("on the phone"))
        assertEquals(1, s.requestCount)
        assertNull(c.problem)
        assertEquals(Infill.Seam(), c.seam) // nothing comes out of the field
        s.shutdown()
    }

    @Test fun anEmptyReplyKeepsThePartCleanedAtAPauseToo() {
        val s = server(says("<text></text>"))
        val c = GeminiCleaner("k", GeminiRequest.FLASH_LITE, OkHttpClient(), s.url("/").toString())
        assertEquals("Try it on the phone", c.clean("Try it", "on the phone"))
        s.shutdown()
    }

    @Test fun anEmptyReplyToALongerDictationIsAskedAgain() {
        val s = server(says("<text></text>"), says("<text>We should meet at the trailhead at seven tomorrow morning.</text>"))
        val c = GeminiCleaner("k", GeminiRequest.FLASH_LITE, OkHttpClient(), s.url("/").toString())
        assertEquals("We should meet at the trailhead at seven tomorrow morning.", c.clean("we should meet at the trailhead at seven tomorrow morning"))
        assertEquals(2, s.requestCount)
        s.shutdown()
    }

    @Test fun googlesErrorMessageIsShown() {
        val s = server(MockResponse().setResponseCode(401).setBody("""{"error":{"code":"authentication","message":"API key not valid."}}"""))
        val c = GeminiCleaner("bad", GeminiRequest.FLASH_LITE, OkHttpClient(), s.url("/v1beta/interactions").toString())
        assertNull(c.clean("hello there"))
        s.shutdown()
        assertEquals("Gemini answered 401: API key not valid.", c.problem)
    }

    @Test fun theSendFinderBodyKeepsItsTextAndDropsTheScreenshot() {
        val openAI = """{"model":"gpt-6-luna","instructions":"Pick Send.","input":[{"role":"user","content":[{"type":"input_image","image_url":"data:image/jpeg;base64,AAAA"},{"type":"input_text","text":"1. Send\n2. Attach"}]}],"max_output_tokens":30}"""
        val body = JSONObject(GeminiRequest.fromOpenAI(openAI, GeminiRequest.FLASH_LITE))
        assertEquals("Pick Send.", body.getString("system_instruction"))
        assertEquals("1. Send\n2. Attach", body.getString("input"))
        assertEquals(30 + GeminiRequest.THINKING_ROOM, body.getJSONObject("generation_config").getInt("max_output_tokens"))
    }

    @Test fun flashLiteIsAThirdCleanupModelOnItsOwnKey() {
        assertTrue(CleanupModels.FLASH_LITE in CleanupModels.IDS)
        assertEquals(CleanupModels.Provider.GOOGLE, CleanupModels.provider(CleanupModels.FLASH_LITE))
        assertEquals(Secrets.GEMINI, CleanupModels.keyName(CleanupModels.FLASH_LITE))
        assertEquals(CleanupModels.Provider.OPENAI, CleanupModels.provider(CleanupModels.LUNA))
        assertEquals(CleanupModels.Provider.ANTHROPIC, CleanupModels.provider(CleanupModels.HAIKU))
        assertEquals(0.30 * 1000 / 1_000_000 + 2.50 * 100 / 1_000_000, Pricing.claudeCost("gemini-3.5-flash-lite", 1000, 100)!!, 1e-12)
    }
}
