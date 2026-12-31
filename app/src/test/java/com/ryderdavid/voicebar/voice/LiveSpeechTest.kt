package com.ryderdavid.voicebar.voice

import okhttp3.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.ByteString
import org.json.JSONObject
import org.msgpack.core.MessagePack
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.*

class LiveSpeechTest {
    private class Capture : Transcriber.Listener {
        val drafts = mutableListOf<String>()
        val commits = mutableListOf<String>()
        val errors = mutableListOf<String>()
        val ready = CountDownLatch(1)
        override fun onReady() = ready.countDown()
        override fun onPartial(text: String) { drafts.add(text) }
        override fun onCommitted(text: String) { commits.add(text) }
        override fun onError(message: String) { errors.add(message) }
    }

    private fun fish(type: String, text: String = "") = MessagePack.newDefaultBufferPacker().use {
        it.packMapHeader(2).packString("type").packString(type).packString("text").packString(text)
        ByteString.of(*it.toByteArray())
    }

    private inner class Peer(val engine: LiveSpeech, val stall: Boolean) : WebSocketListener() {
        var audio = 0
        var model = ""
        override fun onMessage(webSocket: WebSocket, text: String) {
            if (text.isEmpty() && engine == LiveSpeech.SONIOX) {
                webSocket.send("""{"tokens":[{"text":"e sky","is_final":true}]}""")
                webSocket.send("""{"tokens":[],"finished":true}""")
                return
            }
            val msg = JSONObject(text)
            when (msg.optString("type")) {
                "finish" -> if (!stall) {
                    webSocket.send("""{"type":"transcript","text":"Blue sky","is_final":true}""")
                    webSocket.send("""{"type":"finished"}""")
                }
                "start" -> {
                    model = msg.getString("model")
                    webSocket.send("""{"type":"ready"}""")
                }
                else -> model = msg.getString("model")
            }
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            when (engine) {
                LiveSpeech.FISH -> when (FishFrames.decode(bytes).getString("type")) {
                    "config" -> webSocket.send(fish("session_started"))
                    "audio" -> {
                        audio++
                        webSocket.send(fish("draft", "<|speaker:7|> Blue sea"))
                    }
                    "audio_done" -> if (!stall) {
                        webSocket.send(fish("committed", "<|speaker:7|> Blue <|speaker:12|> sky"))
                        webSocket.send(fish("session_done"))
                    }
                }
                LiveSpeech.AIRCAPS -> {
                    audio++
                    webSocket.send("""{"type":"transcript","text":"Blue sea","is_final":false}""")
                }
                LiveSpeech.SONIOX -> if (bytes.size > 0) {
                    audio++
                    webSocket.send("""{"tokens":[{"text":"Blu","is_final":true},{"text":"e sea","is_final":false}]}""")
                }
            }
        }
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
    }

    private fun session(engine: LiveSpeech, stall: Boolean = false, cancel: Boolean = false) {
        MockWebServer().use { server ->
            val peer = Peer(engine, stall)
            server.enqueue(MockResponse().withWebSocketUpgrade(peer))
            val t = LiveTranscriber(engine, "sample", OkHttpClient(), server.url("/").toString(), if (stall) 300 else 3000)
            val capture = Capture()
            val done = CountDownLatch(1)
            t.start(capture)
            if (cancel) {
                assertTrue(capture.ready.await(3, TimeUnit.SECONDS))
                t.cancel()
            }
            t.send(ByteArray(640) { 3 })
            t.finish { done.countDown() }
            assertTrue(done.await(4, TimeUnit.SECONDS))
            val req = server.takeRequest(1, TimeUnit.SECONDS)!!
            assertEquals("Bearer sample", req.getHeader("Authorization"))
            assertEquals(!stall && !cancel, t.allIn)
            assertTrue(capture.errors.isEmpty())
            if (cancel || stall) {
                assertTrue(capture.commits.isEmpty())
                return
            }
            assertEquals(1, peer.audio)
            assertEquals(engine.model, if (engine == LiveSpeech.FISH) req.getHeader("model") else peer.model)
            assertEquals("Blue sea", capture.drafts.first())
            assertEquals(listOf("Blue sky"), capture.commits)
        }
    }

    @Test fun soniox() = session(LiveSpeech.SONIOX)
    @Test fun fishAudio() = session(LiveSpeech.FISH)

    @Test fun fishRequestsPrimarySpeakerAndLiveDrafts() {
        MessagePack.newDefaultUnpacker(FishFrames.frame("config").toByteArray()).use { u ->
            val config = JSONObject(u.unpackValue().toJson())
            val results = config.getJSONObject("results")
            assertTrue(results.getBoolean("diarize"))
            assertTrue(results.getBoolean("primary_speaker"))
            assertTrue(results.getBoolean("drafts"))
            assertFalse(u.hasNext())
        }
    }

    @Test fun fishRemovesOnlySpeakerMarkers() {
        fun decode(text: String) = FishFrames.decode(fish("draft", text)).getString("text")
        assertEquals("", decode("<|speaker:4|> "))
        assertEquals("Blue sky", decode("Blue<|speaker:2|>sky"))
        assertEquals("Speaker 3:  blue", decode("Speaker 3:  blue"))
    }

    @Test fun fishRemovesPauseMarkers() {
        for (type in listOf("draft", "committed")) {
            fun decode(text: String) = FishFrames.decode(fish(type, text)).getString("text")
            assertEquals("Blue sky over water", decode("Blue [pause] sky [pause] over water"))
            assertEquals("Blue sky", decode("[pause] Blue[PAUSE]sky [pause]"))
            assertEquals("Blue, sky.", decode("Blue [pause], sky [pause]."))
            assertEquals("Blue, sky", decode("Blue, [pause] sky"))
            assertEquals("Blue sky", decode("<|speaker:0|> Blue [long pause] [pause] <|speaker:0|> sky"))
            assertEquals("", decode("[pause]"))
            assertEquals("Press pause, then [stop]", decode("Press pause, then [stop]"))
        }
    }
    @Test fun airCaps() = session(LiveSpeech.AIRCAPS)
    @Test fun stopTimesOut() = session(LiveSpeech.AIRCAPS, stall = true)
    @Test fun cancelIgnoresAudio() = session(LiveSpeech.FISH, cancel = true)

    @Test fun sonioxMustConfirmAfterUpgradeWithoutAudio() {
        MockWebServer().use { server ->
            for (failure in listOf(true, false)) {
                server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                    override fun onMessage(webSocket: WebSocket, text: String) {
                        if (text.isEmpty()) webSocket.send(if (failure)
                            """{"error_code":402,"error_message":"private account data"}"""
                            else """{"tokens":[],"finished":true}""")
                    }
                    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
                }))
                val message = KeyChecks.live(LiveSpeech.SONIOX, "sample", server.url("/").toString())
                assertEquals(if (failure) "Soniox is out of API credit" else null, message)
            }
        }
    }

    @Test fun fishDistinguishesPermissionBalanceAndSpendLimit() {
        MockWebServer().use { server ->
            fun checkError(status: Int, reason: String, expected: String) {
                server.enqueue(MockResponse().setResponseCode(status).setHeader("x-fish-error-code", reason))
                val message = KeyChecks.live(LiveSpeech.FISH, "sample", server.url("/").toString())
                assertTrue(message.orEmpty().contains(expected))
            }
            checkError(403, "insufficient_scope", "stt:write")
            checkError(402, "api_key_spend_limit_exceeded", "spending limit")
            checkError(402, "insufficient_balance", "API credit")
        }
    }

    @Test fun rejectedKeysNeverLeak() {
        MockWebServer().use { server ->
            LiveSpeech.entries.forEach { engine ->
                server.enqueue(MockResponse().setResponseCode(401).setBody("private response"))
                assertEquals("${engine.label} rejected the API key",
                    KeyChecks.live(engine, "sample", server.url("/").toString()))
            }
        }
    }

    @Test fun boundaryDoesNotLeakOrRepeat() {
        val s = SonioxText()
        val c = Capture()
        s.update(JSONObject("""{"tokens":[{"text":"One","is_final":true},{"text":"<fin>","is_final":true},{"text":"Two","is_final":false}]}"""), c)
        assertEquals(listOf("One"), c.commits)
        assertEquals(listOf("Two"), c.drafts)
        s.update(JSONObject("""{"tokens":[{"text":"Three","is_final":true}],"finished":true}"""), c)
        assertEquals(listOf("One", "Three"), c.commits)
    }
}
