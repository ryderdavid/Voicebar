package com.ryderdavid.voicebar.voice

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.ryderdavid.voicebar.CleanupModels
import com.ryderdavid.voicebar.DictationFix
import com.ryderdavid.voicebar.SendCheck
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DictationQuestionCleanupTest {
    private fun client(code: Int = 200, reply: (Request) -> String) = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val text = reply(request)
        val body = when (request.url.encodedPath) {
            "/v1/messages" -> JSONObject().put("content", JSONArray().put(JSONObject()
                .put("type", "text").put("text", text)))
            "/v1/responses" -> JSONObject().put("output", JSONArray().put(JSONObject()
                .put("type", "message").put("content", JSONArray().put(JSONObject()
                    .put("type", "output_text").put("text", text)))))
            "/v1beta/interactions" -> JSONObject().put("status", "completed").put("steps", JSONArray().put(JSONObject()
                .put("type", "model_output").put("content", JSONArray().put(JSONObject()
                    .put("type", "text").put("text", text)))))
            "/api/v1/chat/completions" -> JSONObject().put("choices", JSONArray().put(JSONObject()
                .put("finish_reason", "stop").put("message", JSONObject().put("role", "assistant").put("content", text))))
            else -> error("Unexpected cleanup endpoint ${request.url.encodedPath}")
        }
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code)
            .message("Test response").body(body.toString().toResponseBody()).build()
    }.build()

    private fun instructions(request: Request): String {
        val buffer = Buffer()
        checkNotNull(request.body).writeTo(buffer)
        val json = JSONObject(buffer.readUtf8())
        if (request.url.encodedPath == "/api/v1/chat/completions") return json.getJSONArray("messages").getJSONObject(0).getString("content")
        return json.getString(when (request.url.encodedPath) {
            "/v1/messages" -> "system"
            "/v1beta/interactions" -> "system_instruction"
            else -> "instructions"
        })
    }

    private fun cleaner(provider: CleanupModels.Provider, client: OkHttpClient, around: Around? = null): Cleaner =
        when (provider) {
            CleanupModels.Provider.ANTHROPIC -> ClaudeCleaner("test", "claude-test", client, around = { around })
            CleanupModels.Provider.OPENAI -> OpenAICleaner("test", "gpt-test", client, around = { around })
            CleanupModels.Provider.GOOGLE -> GeminiCleaner("test", "gemini-test", client, around = { around })
            CleanupModels.Provider.OPENROUTER -> OpenRouterCleaner("test", "vendor/test", client, "https://openrouter.ai/api/v1/chat/completions", around = { around })
        }

    @Test fun cloudCleanersGuardFinalAndPausedReplies() {
        for (provider in CleanupModels.Provider.entries) {
            var reply = "Are you ready?\nYEAH!"
            val routes = mutableListOf<String>()
            val cleaner = cleaner(provider, client { request ->
                routes.add(request.url.encodedPath)
                assertTrue("Never supply a reply" in instructions(request))
                assertTrue("Keep any reply the speaker dictated" in instructions(request))
                "<text>$reply</text>"
            })
            assertEquals("Are you ready?", cleaner.clean("are you ready"))
            reply = "Did you say yes?\nYES."
            assertEquals("Did you say yes?", cleaner.cleanAtPause("", "did you say yes"))
            reply = "First line.\nAre you ready?\nSure!"
            assertEquals(reply, cleaner.clean("First line.\nAre you ready?", "sure, um"))
            reply = "Are you ready?"
            assertEquals(reply, cleaner.clean("are you ready"))
            reply = "Yes, that works."
            assertEquals(reply, cleaner.clean("um yes that works"))
            val path = when (provider) {
                CleanupModels.Provider.ANTHROPIC -> "/v1/messages"
                CleanupModels.Provider.OPENAI -> "/v1/responses"
                CleanupModels.Provider.GOOGLE -> "/v1beta/interactions"
                CleanupModels.Provider.OPENROUTER -> "/api/v1/chat/completions"
            }
            assertEquals(List(5) { path }, routes)
        }
    }

    @Test fun cloudCleanersRemoveEchoedFieldTextBeforeCheckingTheReply() {
        for (provider in CleanupModels.Provider.entries) {
            val around = Around("", "See you tomorrow.")
            val cleaner = cleaner(provider, client { "<text>Can you send it? Sure. ${around.after}</text>" }, around)
            assertEquals("Can you send it?", cleaner.clean("can you send it"))
        }
    }

    @Test fun localCleanupAndCloudFallbackUseTheSameGuard() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        var reply = "<text>Can you hear me?\nSURE?!</text>"
        val local = LocalCleaner(context, generate = { system, user, _, _ ->
            assertTrue("Never supply a reply" in system)
            assertTrue("can you hear me" in user.lowercase())
            LocalLm.Reply(reply, null, 1)
        })
        assertEquals("Can you hear me?", local.clean("can you hear me"))

        val fallback = FallbackCleaner(ClaudeCleaner("test", "claude-test", client(code = 401) { "" }), local)
        assertEquals("Can you hear me?", fallback.cleanAtPause("", "can you hear me"))
        assertEquals(LocalCleaner.SERVICE, fallback.service)
        reply = "<text>Can you hear me?\nSure.</text>"
        val rejectsReply = FallbackCleaner(
            OpenAICleaner("test", "gpt-test", client { "<text>Can you hear me? Yeah. Sure.</text>" }),
            local,
        )
        assertEquals("Can you hear me?\nSure.", rejectsReply.clean("Can you hear me?", "sure"))
        assertEquals(LocalCleaner.SERVICE, rejectsReply.service)
        assertEquals("Can you hear me?\nSure.", fallback.clean("Can you hear me?", "sure"))
    }

    @Test fun pauseAndFinishDeliverGuardedTextFromARealCleaner() {
        lateinit var callback: Transcriber.Listener
        val recognizer = object : Transcriber {
            override fun start(listener: Transcriber.Listener) { callback = listener }
            override fun send(pcm: ByteArray) {}
            override fun cancel() {}
            override fun finish(onDone: () -> Unit) {
                callback.onCommitted("yeah")
                onDone()
            }
        }
        val audio = object : AudioSource {
            override fun start(onChunk: (ByteArray) -> Unit, onLevel: (Float) -> Unit) = true
            override fun stop() {}
        }
        val cloud = cleaner(CleanupModels.Provider.OPENAI, client { "<text>Can you hear me?\nYeah.</text>" })
        val events = mutableListOf<String>()
        val ui = object : DictationController.Ui {
            override fun onListening() {}
            override fun onLevel(level: Float) {}
            override fun onLiveText(text: String) { events.add("live:$text") }
            override fun onCleaning(raw: String) {}
            override fun onResult(text: String) { events.add("result:$text") }
            override fun onIdle() {}
            override fun onError(message: String) = error(message)
        }
        val controller = DictationController(audio, { recognizer }, { cloud }, ui,
            main = { it.run() }, background = { it.run() })
        assertTrue(controller.start())
        callback.onCommitted("can you hear me")
        controller.pause()
        assertEquals("live:Can you hear me?", events.last())
        controller.stop(cancel = false)
        assertEquals("result:Can you hear me?\nYeah.", events.last())
    }

    @Test fun automaticFixDropsInventedRepliesAndAllowsExplicitEdits() {
        for (provider in CleanupModels.Provider.entries) {
            val choice = CleanupModels.Choice("test", provider, "test")
            val fixClient = client { request ->
                assertTrue("Add a reply only if <fix> explicitly asks" in instructions(request))
                "<text>Can you hear me?\nYeah.</text>"
            }
            assertEquals("Can you hear me?", DictationFix.fix("Can you hear me?", "", choice, fixClient, { _, _, _ -> }))
            val answered = "Can you hear me?\nYeah."
            assertEquals(answered, DictationFix.fix(answered, "", choice, fixClient, { _, _, _ -> }))
            assertEquals(answered, DictationFix.fix("Can you hear me?", "add Yeah after the question", choice, fixClient, { _, _, _ -> }))
            assertNull(SendCheck.check("Can you hear me?", choice, client { "<text>$answered</text>" }, { _, _, _ -> }))
        }
    }
}
