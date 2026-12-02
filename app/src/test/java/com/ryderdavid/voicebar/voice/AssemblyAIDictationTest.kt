package com.ryderdavid.voicebar.voice

import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The AssemblyAI Dictation contract against a local mock server only: no real audio, key or network (voicebar-6z8). */
@RunWith(RobolectricTestRunner::class)
class AssemblyAIDictationTest {
    private val heard = "um so can you uh send me the q3 numbers before the meeting tomorrow thanks"
    private val pcm = ByteArray(3200) { (it % 7).toByte() } // 0.1 s of fake samples

    private fun server(vararg responses: MockResponse) = MockWebServer().apply { responses.forEach { enqueue(it) }; start() }
    private fun ok(body: String) = MockResponse().setBody(body).setHeader("Content-Type", "application/json")
    private fun reply(text: String, polished: String?, error: String? = null) =
        """{"text":${q(text)},"words":[],"confidence":0.97,"llm_response":${polished?.let(::q) ?: "null"},"llm_error":${error?.let(::q) ?: "null"},"audio_duration_ms":100,"session_id":"s-1","request_time_ms":300}"""
    private fun q(s: String) = org.json.JSONObject.quote(s)
    private fun finalizer(s: MockWebServer, client: OkHttpClient = OkHttpClient()) = AssemblyAIDictation("test-key", client, s.url("/v1/transcribe").toString())

    @Test fun theRequestIsTheDocumentedMultipartPostWithTheRawKey() {
        val s = server(ok(reply("Um, so can you, uh, send me the Q3 numbers before the meeting tomorrow? Thanks.",
            "So can you send me the Q3 numbers before the meeting tomorrow? Thanks.")))
        val out = finalizer(s).finish(pcm, heard)
        val req = s.takeRequest(); s.shutdown()
        assertEquals("POST", req.method)
        assertEquals("/v1/transcribe", req.path)
        assertEquals("test-key", req.getHeader("Authorization"), "the raw key, no Bearer")
        assertTrue(req.getHeader("Content-Type")!!.startsWith("multipart/form-data; boundary="))
        val body = req.body.readByteArray()
        val text = String(body, Charsets.ISO_8859_1)
        val config = text.indexOf("name=\"config\"")
        val audio = text.indexOf("name=\"audio\"; filename=\"dictation.wav\"")
        assertTrue(config in 0 until audio, "config first, then audio")
        assertTrue(text.substring(config, audio).contains("Content-Type: application/json"))
        assertTrue(text.substring(config, audio).contains("\r\n\r\n{}\r\n"), "the default cleanup, nothing else set")
        assertTrue(text.substring(audio).contains("Content-Type: audio/wav"))
        val riff = text.indexOf("RIFF", audio)
        val wav = body.copyOfRange(riff, riff + 44 + pcm.size)
        assertEquals(AssemblyAIDictationProtocol.wav(pcm).toList(), wav.toList(), "the whole recording, as WAV")
        assertEquals("So can you send me the Q3 numbers before the meeting tomorrow? Thanks.", out)
    }

    @Test fun theWavHeaderSays16kHzMono16Bit() {
        val w = AssemblyAIDictationProtocol.wav(ByteArray(10))
        fun int(at: Int) = (w[at].toInt() and 0xff) or ((w[at + 1].toInt() and 0xff) shl 8) or ((w[at + 2].toInt() and 0xff) shl 16) or ((w[at + 3].toInt() and 0xff) shl 24)
        fun short(at: Int) = (w[at].toInt() and 0xff) or ((w[at + 1].toInt() and 0xff) shl 8)
        assertEquals(54, w.size)
        assertEquals("RIFF", String(w, 0, 4)); assertEquals(46, int(4)); assertEquals("WAVE", String(w, 8, 4))
        assertEquals(1, short(20), "PCM"); assertEquals(1, short(22), "mono"); assertEquals(16000, int(24))
        assertEquals(32000, int(28)); assertEquals(2, short(32)); assertEquals(16, short(34))
        assertEquals("data", String(w, 36, 4)); assertEquals(10, int(40))
    }

    @Test fun aFailedRewriteIsNotUsedEvenWithTheTranscriptThere() {
        val s = server(ok(reply("so can you send me the q3 numbers before the meeting tomorrow thanks", null, "timeout")))
        val f = finalizer(s)
        assertNull(f.finish(pcm, heard)); s.shutdown()
        assertEquals("AssemblyAI's cleanup failed (timeout)", f.problem)
    }

    @Test fun aProviderTranscriptThatMissedWhatWasHeardLiveIsRejected() {
        // AssemblyAI heard only the start; its rewrite of that would lose the rest
        val s = server(ok(reply("So can you send me", "So can you send me?")))
        val f = finalizer(s)
        assertNull(f.finish(pcm, heard)); s.shutdown()
        assertTrue(f.problem!!.startsWith("AssemblyAI's transcript left out"), f.problem)
    }

    @Test fun aRewriteThatDropsMostOfWhatWasSaidIsRejected() {
        val s = server(ok(reply("Um, so can you, uh, send me the Q3 numbers before the meeting tomorrow? Thanks.", "Thanks.")))
        val f = finalizer(s)
        assertNull(f.finish(pcm, heard)); s.shutdown()
        assertTrue(f.problem!!.startsWith("AssemblyAI's reply left out"), f.problem)
    }

    @Test fun aRewriteFarLongerThanWhatWasSaidIsRejected() {
        val long = "So can you send me the Q3 numbers before the meeting tomorrow? Thanks. " + "And here is a lot more text nobody said. ".repeat(10)
        val s = server(ok(reply("so can you send me the q3 numbers before the meeting tomorrow thanks", long)))
        val f = finalizer(s)
        assertNull(f.finish(pcm, heard)); s.shutdown()
        assertEquals("AssemblyAI's reply was far longer than what you said", f.problem)
    }

    @Test fun errorsSayWhyInEitherDocumentedShape() {
        val s = server(
            MockResponse().setResponseCode(401).setBody("""{"status":401,"title":"Unauthorized","detail":"Invalid API key"}"""),
            MockResponse().setResponseCode(503).setBody("""{"error":"server at capacity","error_code":"capacity_exceeded"}"""),
            ok("""{"session_id":"s-2"}"""),
        )
        val f = finalizer(s)
        assertNull(f.finish(pcm, heard)); assertEquals("AssemblyAI answered 401: Invalid API key", f.problem)
        assertNull(f.finish(pcm, heard)); assertEquals("AssemblyAI answered 503: server at capacity", f.problem)
        assertNull(f.finish(pcm, heard)); assertEquals("AssemblyAI's reply wasn't readable", f.problem)
        assertEquals(3, s.requestCount, "never asked again on its own"); s.shutdown()
    }

    @Test fun aSlowReplyTimesOutAsAnException() {
        val s = server(ok(reply(heard, "So.")).setBodyDelay(2, TimeUnit.SECONDS))
        val client = OkHttpClient.Builder().callTimeout(300, TimeUnit.MILLISECONDS).build()
        assertFailsWith<java.io.InterruptedIOException> { finalizer(s, client).finish(pcm, heard) }
        s.shutdown()
    }

    @Test fun nothingIsSentWithoutAudioOrWords() {
        val s = server()
        val f = finalizer(s)
        assertNull(f.finish(ByteArray(0), heard)); assertNull(f.finish(pcm, " "))
        assertEquals(0, s.requestCount); s.shutdown()
    }

    @Test fun theRecordingIsCappedAndLetGo() {
        val b = RecordingBuffer(maxBytes = 10)
        b.add(ByteArray(6)); b.add(ByteArray(4))
        assertEquals(10, b.take()!!.size)
        assertNull(b.take(), "taken once: nothing kept")
        val over = RecordingBuffer(maxBytes = 10)
        over.add(ByteArray(6)); over.add(ByteArray(6)); over.add(ByteArray(1))
        assertTrue(over.overflowed)
        assertNull(over.take(), "part of a recording is never sent")
        val dropped = RecordingBuffer(maxBytes = 10)
        dropped.add(ByteArray(3)); dropped.drop()
        assertNull(dropped.take())
        assertEquals(120 * 16000 * 2, RecordingBuffer.MAX_BYTES)
    }
}
