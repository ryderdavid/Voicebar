package com.ryderdavid.voicebar.voice

import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** voicebar-495c.3: Gemini Transcribe Live, its messages and a session against a fake server. */
class GeminiLiveTest {
    private val server = MockWebServer()
    private val client = OkHttpClient()

    @After fun stop() { server.shutdown() }

    @Test fun theSetupAsksForVerbatimSpeechWithOurOwnPausesAndTheDictionary() {
        val j = JSONObject(GeminiLiveProtocol.setup(listOf("Voicebar", " Ryder ", "", "Voicebar")))
        val setup = j.getJSONObject("setup")
        assertEquals("models/gemini-transcribe-live-1", setup.getString("model"))
        assertTrue(setup.getJSONObject("realtimeInputConfig").getJSONObject("automaticActivityDetection").getBoolean("disabled"))
        val t = setup.getJSONObject("inputAudioTranscription")
        assertEquals("VERBATIM", t.getString("mode"))
        assertEquals("""["Voicebar","Ryder"]""", t.getJSONArray("customVocabulary").toString())
        assertEquals("en-US", t.getJSONArray("languageCodes").getString(0))
        assertFalse(JSONObject(GeminiLiveProtocol.setup(emptyList())).getJSONObject("setup").getJSONObject("inputAudioTranscription").has("customVocabulary"))
    }

    @Test fun audioIsBase64Pcm16k() {
        val a = JSONObject(GeminiLiveProtocol.audio(byteArrayOf(1, 2, 3))).getJSONObject("realtimeInput").getJSONObject("audio")
        assertEquals("AQID", a.getString("data"))
        assertEquals("audio/pcm;rate=16000", a.getString("mimeType"))
    }

    @Test fun serverMessagesAreRead() {
        assertEquals(listOf(GeminiLiveProtocol.Event.Ready), GeminiLiveProtocol.parse("""{"setupComplete":{}}"""))
        assertEquals(listOf(GeminiLiveProtocol.Event.Interim("hel")), GeminiLiveProtocol.parse("""{"serverContent":{"interimInputTranscription":{"text":"hel"}}}"""))
        assertEquals(listOf(GeminiLiveProtocol.Event.Final("hello."), GeminiLiveProtocol.Event.TurnComplete),
            GeminiLiveProtocol.parse("""{"serverContent":{"inputTranscription":{"text":"hello."},"turnComplete":true}}"""))
        // what the service really sends at a turn's end (2026-12-15)
        assertEquals(listOf(GeminiLiveProtocol.Event.TurnComplete),
            GeminiLiveProtocol.parse("""{"serverContent":{},"voiceActivity":{"type":"ACTIVITY_END","audioOffset":"5.440s"}}"""))
        assertEquals(listOf(GeminiLiveProtocol.Event.Other), GeminiLiveProtocol.parse("""{"serverContent":{},"voiceActivity":{"type":"ACTIVITY_START"}}"""))
        assertEquals(listOf(GeminiLiveProtocol.Event.Other), GeminiLiveProtocol.parse("""{"serverContent":{"generationComplete":true}}"""))
        assertEquals(listOf(GeminiLiveProtocol.Event.GoAway("30s")), GeminiLiveProtocol.parse("""{"goAway":{"timeLeft":"30s"}}"""))
        assertEquals(listOf(GeminiLiveProtocol.Event.Other), GeminiLiveProtocol.parse("not json"))
        assertEquals(listOf(GeminiLiveProtocol.Event.Other), GeminiLiveProtocol.parse("""{"usageMetadata":{}}"""))
    }

    @Test fun theKeyNeverReachesTheLog() {
        val url = GeminiLiveProtocol.url("wss://x", "secret-key")
        assertTrue("key=secret-key" in url)
        assertFalse("secret" in GeminiLiveProtocol.redact(url))
    }

    @Test fun closingReasonsAreSaidPlainly() {
        assertEquals("Gemini rejected the API key", GeminiLiveProtocol.describe(403, null))
        assertEquals("Gemini rejected the API key", GeminiLiveProtocol.describe(1007, "API key not valid"))
        assertEquals("Gemini's quota is used up", GeminiLiveProtocol.describe(1011, "Quota exceeded"))
        assertEquals("Can't reach the speech service", GeminiLiveProtocol.describe(null, null))
    }

    /**
     * A fake Live API: answers the setup, an interim on the first audio, and a final plus the turn's end at each activityEnd.
     * Like the real service, it sends its JSON in binary frames (text frames went unread on the phone, 2026-12-16).
     */
    private fun fakeServer(received: LinkedBlockingQueue<String>, words: String = "hello world", noFinal: Boolean = false) {
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            var interim = false
            fun WebSocket.sendJson(json: String): Boolean = send(okio.ByteString.Companion.run { json.encodeUtf8() })
            override fun onOpen(webSocket: WebSocket, response: Response) {
                received.add("path " + server.takeRequest().path!!.substringAfter("?"))
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                val j = JSONObject(text)
                when {
                    j.has("setup") -> { received.add("setup"); webSocket.sendJson("""{"setupComplete":{}}""") }
                    j.getJSONObject("realtimeInput").has("activityStart") -> received.add("start")
                    j.getJSONObject("realtimeInput").has("activityEnd") -> {
                        received.add("end")
                        // as the service does it: the final, then generation done, then the activity's end
                        if (!noFinal) webSocket.sendJson("""{"serverContent":{"inputTranscription":{"text":"$words"}}}""")
                        webSocket.sendJson("""{"serverContent":{"generationComplete":true}}""")
                        webSocket.sendJson("""{"serverContent":{},"voiceActivity":{"type":"ACTIVITY_END","audioOffset":"1s"}}""")
                        webSocket.sendJson("""{"serverContent":{"turnComplete":true}}""")
                    }
                    else -> {
                        val bytes = java.util.Base64.getDecoder().decode(j.getJSONObject("realtimeInput").getJSONObject("audio").getString("data"))
                        received.add("audio ${bytes.size}")
                        if (!interim) { interim = true; webSocket.sendJson("""{"serverContent":{"interimInputTranscription":{"text":"hello wor"}}}""") }
                    }
                }
            }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                received.add("closed $code")
                webSocket.close(1000, null)
            }
        }))
    }

    private fun base() = server.url("/").toString().trimEnd('/').replace("http", "ws")

    private class Events : Transcriber.Listener {
        val q = LinkedBlockingQueue<String>()
        override fun onPartial(text: String) { q.add("partial:$text") }
        override fun onCommitted(text: String) { q.add("committed:$text") }
        override fun onError(message: String) { q.add("error:$message") }
        override fun onReady() { q.add("ready") }
        fun next() = q.poll(5, TimeUnit.SECONDS)
    }

    @Test fun aSessionStreamsInPiecesAndEachTurnComesBackOnce() {
        val received = LinkedBlockingQueue<String>()
        fakeServer(received)
        val audioMs = LinkedBlockingQueue<Long>()
        val t = GeminiLiveTranscriber("test-key", client, vocabulary = listOf("Voicebar"), baseUrl = base(), pauseMs = 10_000,
            onAudio = { audioMs.add(it) }, log = {})
        val ev = Events()
        t.start(ev)
        assertEquals("path key=test-key", received.poll(5, TimeUnit.SECONDS))
        assertEquals("setup", received.poll(5, TimeUnit.SECONDS), "the setup goes first")
        assertEquals("ready", ev.next())
        // 32 ms windows: they go out in pieces of about 100 ms
        repeat(4) { t.send(ByteArray(1024) { 1 }) }
        assertEquals("start", received.poll(5, TimeUnit.SECONDS))
        assertEquals("audio 4096", received.poll(5, TimeUnit.SECONDS))
        assertEquals("partial:hello wor", ev.next())
        t.send(ByteArray(1024) { 1 })
        t.commit()
        assertEquals("audio 1024", received.poll(5, TimeUnit.SECONDS), "what's left goes before the turn ends")
        assertEquals("end", received.poll(5, TimeUnit.SECONDS))
        assertEquals("partial:hello world", ev.next())
        assertEquals("committed:hello world", ev.next())
        val done = CountDownLatch(1)
        t.finish { done.countDown() }
        assertTrue(done.await(5, TimeUnit.SECONDS), "nothing left out: finished at once")
        assertEquals("closed 1000", received.poll(5, TimeUnit.SECONDS))
        assertEquals(160L, audioMs.poll(1, TimeUnit.SECONDS), "5120 bytes of 16 kHz 16-bit mono")
    }

    @Test fun finishingWaitsForTheLastTurn() {
        val received = LinkedBlockingQueue<String>()
        fakeServer(received, words = "last words")
        val t = GeminiLiveTranscriber("k", client, baseUrl = base(), pauseMs = 10_000, log = {})
        val ev = Events()
        t.start(ev)
        assertEquals("ready", ev.next())
        t.send(ByteArray(3200) { 1 })
        assertEquals("partial:hello wor", ev.next())
        t.finish { ev.q.add("finished") }
        assertEquals("partial:last words", ev.next())
        assertEquals("committed:last words", ev.next())
        assertEquals("finished", ev.next())
    }

    @Test fun audioStoppingForAMomentEndsTheTurn() {
        val received = LinkedBlockingQueue<String>()
        fakeServer(received, words = "one")
        val t = GeminiLiveTranscriber("k", client, baseUrl = base(), pauseMs = 150, log = {})
        val ev = Events()
        t.start(ev)
        assertEquals("ready", ev.next())
        t.send(ByteArray(3200) { 1 })
        assertEquals("partial:hello wor", ev.next())
        assertEquals("partial:one", ev.next())
        assertEquals("committed:one", ev.next(), "no commit asked for: the pause did it")
        t.cancel()
    }

    /** Seen on 23 of 325 real turns (2026-12-15): the turn ends with interim text and no final. The interim stands. */
    @Test fun aTurnThatEndsWithNoFinalKeepsWhatWasHeard() {
        val received = LinkedBlockingQueue<String>()
        fakeServer(received, noFinal = true)
        val t = GeminiLiveTranscriber("k", client, baseUrl = base(), pauseMs = 10_000, log = {})
        val ev = Events()
        t.start(ev)
        assertEquals("ready", ev.next())
        t.send(ByteArray(3200) { 1 })
        assertEquals("partial:hello wor", ev.next())
        t.finish { ev.q.add("finished") }
        assertEquals("committed:hello wor", ev.next())
        assertEquals("finished", ev.next())
    }

    @Test fun theKeepAliveInALongPauseOpensNoTurn() {
        val received = LinkedBlockingQueue<String>()
        fakeServer(received)
        val t = GeminiLiveTranscriber("k", client, baseUrl = base(), pauseMs = 100, log = {})
        val ev = Events()
        t.start(ev)
        assertEquals("ready", ev.next())
        received.clear()
        t.send(ByteArray(CloudStream.KEEPALIVE_SAMPLES * 2))
        assertEquals("audio 3200", received.poll(5, TimeUnit.SECONDS))
        assertNull(received.poll(400, TimeUnit.MILLISECONDS), "no start, no end")
        assertFalse(ev.q.any { it.startsWith("committed") }, "no empty turn")
        t.cancel()
    }

    @Test fun aRejectedKeyIsSaidPlainly() {
        server.enqueue(MockResponse().setResponseCode(403))
        val t = GeminiLiveTranscriber("bad", client, baseUrl = base(), log = {})
        val ev = Events()
        t.start(ev)
        assertEquals("error:Gemini rejected the API key", ev.next())
    }
}
