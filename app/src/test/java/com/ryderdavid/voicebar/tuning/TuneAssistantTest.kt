package com.ryderdavid.voicebar.tuning

import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** voicebar-h1rk: the tuning assistant's request, and what it makes of the model's answer. */
class TuneAssistantTest {
    private fun answer(reply: String, changes: List<Triple<String, String, String>>, stop: String = "end_turn") = JSONObject()
        .put("stop_reason", stop)
        .put("usage", JSONObject().put("input_tokens", 100).put("output_tokens", 20))
        .put("content", JSONArray().put(JSONObject().put("type", "thinking").put("thinking", "")).put(JSONObject().put("type", "text").put("text",
            JSONObject().put("reply", reply).put("name", "Gentler autocorrect").put("summary", "Changes fewer words.")
                .put("changes", JSONArray().also { a -> for ((id, v, n) in changes) a.put(JSONObject().put("id", id).put("value", v).put("note", n)) }).toString())))
        .toString()

    @Test fun `the request asks the high reasoning model for a structured answer`() {
        val body = JSONObject(TuneAssistant.body(listOf(TuneAssistant.Turn(true, "it changes my words too much")), "situation"))
        assertEquals(TuneAssistant.MODEL, body.getString("model"))
        assertEquals("adaptive", body.getJSONObject("thinking").getString("type"))
        assertEquals("json_schema", body.getJSONObject("output_config").getJSONObject("format").getString("type"))
        val messages = body.getJSONArray("messages")
        assertEquals("user", messages.getJSONObject(messages.length() - 1).getString("role"))
        // every setting is in the catalog the model reads
        val all = body.toString()
        for (spec in Tuning.specs) assertTrue(spec.id in all, spec.id)
    }

    @Test fun `a proposal keeps only real settings, inside their limits, that differ`() {
        val margin = Tuning.spec("autocorrect.margin")!!
        val reply = TuneAssistant.parse(answer("I'll make autocorrect hold back more.", listOf(
            Triple("autocorrect.margin", "999999", "Changes a word only when it's much surer."),
            Triple("not.a.setting", "3", "nope"),
            Triple("tap.aim_x", Tuning.show(Tuning.spec("tap.aim_x")!!.default as Float), "no change"),
        )), emptyMap())
        assertNotNull(reply)
        val changes = reply.proposal!!.changes
        assertEquals(listOf("autocorrect.margin"), changes.map { it.id })
        assertEquals(margin.max, changes[0].value)
        assertEquals("Gentler autocorrect", reply.proposal!!.name)
    }

    @Test fun `an answer with nothing to change is just a reply`() {
        val reply = TuneAssistant.parse(answer("Which keys do you miss most?", emptyList()), emptyMap())
        assertEquals("Which keys do you miss most?", reply!!.text)
        assertNull(reply.proposal)
    }

    @Test fun `a cut-off or refused answer is no answer`() {
        assertNull(TuneAssistant.parse(answer("half", emptyList(), stop = "max_tokens"), emptyMap()))
        assertNull(TuneAssistant.parse(answer("no", emptyList(), stop = "refusal"), emptyMap()))
        assertNull(TuneAssistant.parse("not json", emptyMap()))
    }

    @Test fun `an unreadable answer is asked for once more`() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("""{"stop_reason":"end_turn","content":[{"type":"text","text":"not json"}]}"""))
        server.enqueue(MockResponse().setBody(answer("Second time lucky.", emptyList())))
        server.start()
        try {
            val result = TuneAssistant.ask(OkHttpClient(), "k", listOf(TuneAssistant.Turn(true, "hi")), "s", emptyMap(), server.url("").toString().trimEnd('/'))
            assertIs<TuneAssistant.Result.Ok>(result)
            assertEquals("Second time lucky.", result.reply.text)
            assertEquals(2, server.requestCount)
        } finally { server.shutdown() }
    }

    private val inner = """{"reply":"Done.","name":"Gentler autocorrect","summary":"Changes fewer words.","changes":[{"id":"autocorrect.original_margin","value":"3","note":"Trusts you more."}]}"""
    private fun solAnswer() = JSONObject().put("status", "completed").put("usage", JSONObject().put("input_tokens", 50).put("output_tokens", 9))
        .put("output", JSONArray().put(JSONObject().put("type", "reasoning")).put(JSONObject().put("type", "message").put("content",
            JSONArray().put(JSONObject().put("type", "output_text").put("text", inner))))).toString()
    private fun neonAnswer() = JSONObject().put("status", "completed").put("usage", JSONObject().put("total_input_tokens", 40).put("total_output_tokens", 5).put("total_thought_tokens", 7))
        .put("steps", JSONArray().put(JSONObject().put("type", "thought")).put(JSONObject().put("type", "model_output").put("content",
            JSONArray().put(JSONObject().put("type", "text").put("text", inner))))).toString()

    @Test fun `when the first model is down the next one with a key answers`() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(529).setBody("""{"error":{"message":"overloaded"}}"""))
        server.enqueue(MockResponse().setBody(solAnswer()))
        server.start()
        try {
            val urls = mapOf(TuneAssistant.Brain.OPUS to server.url("/claude").toString(), TuneAssistant.Brain.SOL to server.url("/sol").toString(), TuneAssistant.Brain.NEON to server.url("/neon").toString())
            val result = TuneAssistant.ask(OkHttpClient(), listOf(TuneAssistant.Brain.OPUS to "ka", TuneAssistant.Brain.SOL to "ko", TuneAssistant.Brain.NEON to "kg"), listOf(TuneAssistant.Turn(true, "too pushy")), "s", emptyMap(), urls)
            assertIs<TuneAssistant.Result.Ok>(result)
            assertEquals(TuneAssistant.Brain.SOL, result.brain); assertEquals(TuneAssistant.Brain.OPUS, result.instead)
            assertEquals("Gentler autocorrect", result.reply.proposal?.name)
            assertEquals(50, result.inputTokens)
            assertEquals("/claude", server.takeRequest().path)
            val sol = server.takeRequest()
            assertEquals("/sol", sol.path); assertEquals("Bearer ko", sol.getHeader("Authorization"))
            val body = JSONObject(sol.body.readUtf8())
            assertEquals("gpt-6.1-sol", body.getString("model"))
            assertEquals("high", body.getJSONObject("reasoning").getString("effort"))
            val format = body.getJSONObject("text").getJSONObject("format")
            assertEquals("json_schema", format.getString("type")); assertTrue(format.getBoolean("strict"))
            assertEquals("user", body.getJSONArray("input").getJSONObject(2).getString("role"))
            assertEquals(2, server.requestCount, "Neon wasn't needed")
        } finally { server.shutdown() }
    }

    @Test fun `Neon is asked through the Interactions API and its thinking counts as output`() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody(neonAnswer()))
        server.start()
        try {
            val turns = listOf(TuneAssistant.Turn(true, "too pushy"), TuneAssistant.Turn(false, "Which words?"), TuneAssistant.Turn(true, "names"))
            val result = TuneAssistant.ask(OkHttpClient(), listOf(TuneAssistant.Brain.NEON to "kg"), turns, "s", emptyMap(), mapOf(TuneAssistant.Brain.NEON to server.url("/neon").toString()))
            assertIs<TuneAssistant.Result.Ok>(result)
            assertEquals(TuneAssistant.Brain.NEON, result.brain); assertEquals(null, result.instead)
            assertEquals(12, result.outputTokens)
            val sent = server.takeRequest()
            assertEquals("kg", sent.getHeader("x-goog-api-key"))
            val body = JSONObject(sent.body.readUtf8())
            assertEquals("gemini-4-neon", body.getString("model"))
            assertEquals("high", body.getJSONObject("generation_config").getString("thinking_level"))
            assertEquals("application/json", body.getJSONObject("response_format").getString("mime_type"))
            assertTrue(body.getString("input").contains("Which words?") && body.getString("input").trimEnd().endsWith("names"))
        } finally { server.shutdown() }
    }

    @Test fun `a model that declines ends it without asking the others`() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("""{"stop_reason":"refusal","content":[]}"""))
        server.start()
        try {
            val urls = mapOf(TuneAssistant.Brain.OPUS to server.url("/claude").toString(), TuneAssistant.Brain.SOL to server.url("/sol").toString())
            val result = TuneAssistant.ask(OkHttpClient(), listOf(TuneAssistant.Brain.OPUS to "ka", TuneAssistant.Brain.SOL to "ko"), listOf(TuneAssistant.Turn(true, "hi")), "s", emptyMap(), urls)
            assertIs<TuneAssistant.Result.Failed>(result)
            assertTrue(result.declined)
            assertEquals(1, server.requestCount)
        } finally { server.shutdown() }
    }

    @Test fun `asking sends the key and reads the reply`() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody(answer("Done.", listOf(Triple("autocorrect.margin", Tuning.show((Tuning.spec("autocorrect.margin")!!.default as Float) + 1f), "Holds back more.")))))
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":{"message":"invalid x-api-key"}}"""))
        server.start()
        try {
            val url = server.url("").toString().trimEnd('/')
            val ok = TuneAssistant.ask(OkHttpClient(), "k", listOf(TuneAssistant.Turn(true, "hi")), "s", emptyMap(), url)
            assertIs<TuneAssistant.Result.Ok>(ok)
            assertEquals(1, ok.reply.proposal!!.changes.size)
            val sent = server.takeRequest()
            assertEquals("k", sent.getHeader("x-api-key"))
            assertEquals("/v1/messages", sent.path)
            assertIs<TuneAssistant.Result.Failed>(TuneAssistant.ask(OkHttpClient(), "k", listOf(TuneAssistant.Turn(true, "hi")), "s", emptyMap(), url))
        } finally { server.shutdown() }
    }

    @Test fun `the tap log becomes evidence and an aim suggestion`() {
        val file = File.createTempFile("taplog", ".jsonl")
        try {
            file.printWriter().use { out ->
                // 80 five-letter words, every tap a little right and low of its key
                repeat(80) { i ->
                    val o = JSONArray().also { a -> repeat(5) { a.put(JSONArray().put(0.2).put(0.1)) } }
                    val line = JSONObject().put("w", "hello").put("o", o).put("g", 150)
                    if (i % 10 == 0) line.put("f", "jello")
                    out.println(line)
                }
                out.println(JSONObject().put("undo", "hello").put("f", "jello"))
            }
            val stats = TapStats.read(file)
            assertEquals(80, stats.words)
            assertEquals(8, stats.fixed)
            assertEquals(1, stats.undone)
            assertEquals(400, stats.taps)
            assertTrue(stats.enoughToJudge)
            val aim = stats.suggestedAim()!!
            assertEquals(0.14f, aim.first, 0.011f)
            assertEquals(0.07f, aim.second, 0.011f)
            assertTrue("right" in stats.evidence())
            assertNull(TapStats.read(File(file.path + ".missing")).suggestedAim())
        } finally { file.delete() }
    }

    /**
     * The real model, on request (it costs a few cents): VOICEBAR_EVAL_KEY_FILE names a file holding
     * a key for VOICEBAR_EVAL_MODEL (opus, the default; sol; or neon). Checks the request is accepted as built and prints what comes back, to read.
     */
    @Test fun `live - the model answers complaints with plain words and usable changes`() {
        val key = System.getenv("VOICEBAR_EVAL_KEY_FILE")?.takeIf { it.isNotBlank() && File(it).exists() }?.let { File(it).readText().trim() }
        org.junit.Assume.assumeTrue("set VOICEBAR_EVAL_KEY_FILE to ask the real model", key != null)
        val client = OkHttpClient.Builder().readTimeout(150, java.util.concurrent.TimeUnit.SECONDS).callTimeout(180, java.util.concurrent.TimeUnit.SECONDS).build()
        val evidence = "From this person's last 900 typed words (tap keyboard):\n- Autocorrect changed 140 of them (16%). The person took 38 of those changes back (27% of changes).\n" +
            "- Taps land on average 0.09 right and 0.02 low of the key's middle (key sizes, 4100 taps).\n- Changes taken back most: \"gonna\" changed to \"gonzo\" ×3, \"ok\" changed to \"oh\" ×2\n"
        val situation = TuneAssistant.situation("built-in", emptyMap(), evidence)
        val asks = System.getenv("VOICEBAR_EVAL_ASK")?.let { listOf(it) } ?: listOf(
            "Autocorrect keeps changing words I typed right, especially short ones and slang. Make it back off.",
            "When I dictate, the cleanup makes me sound too formal. I want it to keep my casual wording and only fix real mistakes.",
            "I keep hitting space by accident in the middle of words when I type fast.",
            "it just feels kind of off",
        )
        val out = StringBuilder()
        for (ask in asks) {
            val result = TuneAssistant.ask(client, listOf(TuneAssistant.Brain.of(System.getenv("VOICEBAR_EVAL_MODEL")) to key!!), listOf(TuneAssistant.Turn(true, ask)), situation, emptyMap())
            out.append("\n=== ").append(ask).append('\n')
            when (result) {
                is TuneAssistant.Result.Failed -> out.append("FAILED: ").append(result.message).append(" ").append(result.detail).append('\n')
                is TuneAssistant.Result.Ok -> {
                    out.append(result.reply.text).append('\n')
                    result.reply.proposal?.let { p ->
                        out.append("-> ").append(p.name).append(": ").append(p.summary).append('\n')
                        for (c in p.changes) out.append("   ").append(c.id).append(" = ").append(Tuning.show(c.value).take(160)).append("  // ").append(c.note).append('\n')
                    }
                    out.append("(").append(result.inputTokens).append(" in, ").append(result.outputTokens).append(" out)\n")
                }
            }
        }
        File(System.getenv("VOICEBAR_EVAL_OUT") ?: "build/tune-live.txt").writeText(out.toString())
        assertTrue("FAILED" !in out, out.toString())
    }
}
