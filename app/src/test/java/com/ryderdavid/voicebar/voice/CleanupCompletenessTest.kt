package com.ryderdavid.voicebar.voice

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** voicebar-16o: providers' unfinished or shortened replies are never the cleaned text. Mocked; no network. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CleanupCompletenessTest {
    private val raw = CleanupGuardTest.LONG_RAW
    private val faithful = raw.replaceFirstChar { it.uppercase() } + "."

    private class Replies(vararg val bodies: String) { var calls = 0 }

    private fun client(r: Replies) = OkHttpClient.Builder().addInterceptor { chain ->
        val body = r.bodies[minOf(r.calls, r.bodies.size - 1)].also { r.calls++ }
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("ok")
            .body(body.toResponseBody()).build()
    }.build()

    private fun claude(text: String, stop: String?) = JSONObject()
        .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", text)))
        .apply { if (stop != null) put("stop_reason", stop) }.toString()

    private fun openai(text: String, status: String?, reason: String? = null) = JSONObject()
        .put("output", JSONArray().put(JSONObject().put("type", "message").put("content",
            JSONArray().put(JSONObject().put("type", "output_text").put("text", text)))))
        .apply { if (status != null) put("status", status) }
        .apply { if (reason != null) put("incomplete_details", JSONObject().put("reason", reason)) }.toString()

    @Test fun claudeCutShortIsNotUsedAndNotAskedAgain() {
        for (stop in listOf("max_tokens", "refusal", "pause_turn")) {
            val r = Replies(claude("<text>${CleanupGuardTest.SHORT_REPLY}", stop))
            val c = ClaudeCleaner("k", "m", client(r))
            assertNull(c.clean(raw))
            assertEquals("Claude's reply was cut short ($stop)", c.problem)
            assertEquals(1, r.calls, "the same request would be cut short again")
        }
        // even a reply that reads complete, if the model says it hit the limit
        val r = Replies(claude("<text>$faithful</text>", "max_tokens"))
        assertNull(ClaudeCleaner("k", "m", client(r)).clean(raw))
        // an unclosed <text> with no stop reason at all
        val u = Replies(claude("<text>${CleanupGuardTest.SHORT_REPLY}", null))
        val cu = ClaudeCleaner("k", "m", client(u))
        assertNull(cu.clean(raw))
        assertEquals("Claude's reply was cut short (no </text>)", cu.problem)
    }

    @Test fun claudeFinishedButShortenedIsAskedOnceMoreThenRejected() {
        val r = Replies(claude("<text>${CleanupGuardTest.SHORT_REPLY}</text>", "end_turn"))
        val c = ClaudeCleaner("k", "m", client(r))
        assertNull(c.clean(raw))
        assertEquals(2, r.calls)
        assertTrue(c.problem!!.startsWith("Claude's reply left out "), c.problem)
        assertEquals(Infill.Seam(), c.seam, "no leftover words come out for a reply not used")
        // asked again, the second reply is whole: that one is used
        val r2 = Replies(claude("<text>${CleanupGuardTest.SHORT_REPLY}</text>", "end_turn"), claude("<text>$faithful</text>", "end_turn"))
        assertEquals(faithful, ClaudeCleaner("k", "m", client(r2)).clean(raw))
        // a pause isn't asked twice
        val p = Replies(claude("<text>${CleanupGuardTest.SHORT_REPLY}</text>", "end_turn"))
        assertNull(ClaudeCleaner("k", "m", client(p)).cleanAtPause("", raw))
        assertEquals(1, p.calls)
    }

    @Test fun claudeWholeRepliesStillPass() {
        assertEquals(faithful, ClaudeCleaner("k", "m", client(Replies(claude("<text>$faithful</text>", "end_turn")))).clean(raw))
        assertEquals("Meet on Wednesday.", ClaudeCleaner("k", "m", client(Replies(claude("<text>Meet on Wednesday.</text>", "stop_sequence"))))
            .clean("Meet on Tuesday.", "no wait wednesday"))
        // an unclosed <text> the model says it finished is still read (the guard checks the words)
        assertEquals("Hello there.", ClaudeCleaner("k", "m", client(Replies(claude("<text>Hello there.", "end_turn")))).clean("hello there"))
    }

    @Test fun openAIIncompleteIsNotUsed() {
        val r = Replies(openai("<text>${CleanupGuardTest.SHORT_REPLY}</text>", "incomplete", "max_output_tokens"))
        val c = OpenAICleaner("k", "m", client(r))
        assertNull(c.clean(raw))
        assertEquals("ChatGPT's reply was cut short (incomplete: max_output_tokens)", c.problem)
        assertEquals(1, r.calls)
        val s = Replies(openai("<text>${CleanupGuardTest.SHORT_REPLY}</text>", "completed"))
        val cs = OpenAICleaner("k", "m", client(s))
        assertNull(cs.clean(raw))
        assertTrue(cs.problem!!.startsWith("ChatGPT's reply left out "), cs.problem)
        assertEquals(faithful, OpenAICleaner("k", "m", client(Replies(openai("<text>$faithful</text>", "completed")))).clean(raw))
    }

    @Test fun thePhonesModelAndTheFallbackUseTheSameGuard() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        var reply = "<text>${CleanupGuardTest.SHORT_REPLY}"
        val local = LocalCleaner(context, generate = { _, _, _, _ -> LocalLm.Reply(reply, null, 1) })
        assertNull(local.clean(raw), "a reply cut at the output limit")
        assertTrue(local.problem!!.startsWith("Gemma's reply left out "), local.problem)
        // Claude cut short: the phone's model has a go, and its whole reply is used
        reply = "<text>$faithful</text>"
        val f = FallbackCleaner(ClaudeCleaner("k", "m", client(Replies(claude("<text>${CleanupGuardTest.SHORT_REPLY}", "max_tokens")))), local)
        assertEquals(faithful, f.clean(raw))
        assertEquals(LocalCleaner.SERVICE, f.service)
        // both shorten it: nothing comes back, and the controller types it as heard
        reply = "<text>${CleanupGuardTest.SHORT_REPLY}</text>"
        val both = FallbackCleaner(OpenAICleaner("k", "m", client(Replies(openai("<text>${CleanupGuardTest.SHORT_REPLY}</text>", "completed")))), local)
        assertNull(both.clean(raw))
    }
}
