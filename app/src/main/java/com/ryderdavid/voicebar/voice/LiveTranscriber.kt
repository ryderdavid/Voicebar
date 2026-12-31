package com.ryderdavid.voicebar.voice

import okhttp3.*
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.json.JSONObject
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** One ordered queue per connection: audio, manual boundaries and Stop may all precede ready. */
internal class LiveTranscriber(
    private val engine: LiveSpeech,
    private val key: String,
    private val http: OkHttpClient,
    private val endpoint: String = engine.url,
    private val finishMs: Long = 3500,
    private val checkingKey: Boolean = false,
    private val usage: (Long, Long) -> Unit = { _, _ -> },
) : Transcriber {
    private val queue = ScheduledThreadPoolExecutor(1).apply {
        setExecuteExistingDelayedTasksAfterShutdownPolicy(false)
    }
    private val pending = ArrayDeque<() -> Boolean>()
    private lateinit var listener: Transcriber.Listener
    private lateinit var socket: WebSocket
    private val soniox = SonioxText()
    private var ready = false
    private var ended = false
    private var done: (() -> Unit)? = null
    private var sent = 0L
    private var opened = 0L
    @Volatile private var cancelled = false
    @Volatile override var allIn = false
        private set

    private fun post(action: () -> Unit) {
        try {
            queue.execute {
                if (!ended && !cancelled) try { action() } catch (_: Exception) { end(false) }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) { /* late socket event */ }
    }

    override fun start(listener: Transcriber.Listener) {
        this.listener = listener
        post {
            socket = http.newWebSocket(engine.request(key, endpoint), events)
            queue.schedule({ if (!ready) end(false) }, 10, TimeUnit.SECONDS)
        }
    }

    private val events = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) = post {
            opened = System.nanoTime()
            val ok = when (engine) {
                LiveSpeech.FISH -> socket.send(FishFrames.frame("config"))
                LiveSpeech.AIRCAPS -> socket.send(JSONObject().put("type", "start").put("model", engine.model)
                    .put("encoding", "pcm_s16le").put("sample_rate", 16000).put("channels", 1).toString())
                LiveSpeech.SONIOX -> socket.send(JSONObject().put("model", engine.model)
                    .put("audio_format", "pcm_s16le").put("sample_rate", 16000).put("num_channels", 1).toString())
            }
            check(ok)
            if (engine == LiveSpeech.SONIOX) {
                // The HTTP upgrade authenticates the key, not the account's ability to stream.
                if (checkingKey) check(socket.send("")) else connected()
            }
        }
        override fun onMessage(webSocket: WebSocket, text: String) = post {
            check(engine != LiveSpeech.FISH)
            receive(JSONObject(text))
        }
        override fun onMessage(webSocket: WebSocket, bytes: ByteString) = post {
            check(engine == LiveSpeech.FISH)
            receive(FishFrames.decode(bytes))
        }
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) = post { end(false) }
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) =
            post { end(false, response?.code, response?.header("x-fish-error-code")) }
    }

    private fun connected() {
        if (ready) return
        ready = true
        listener.onReady()
        while (pending.isNotEmpty()) check(pending.removeFirst()())
    }

    private fun receive(msg: JSONObject) {
        when (engine) {
            LiveSpeech.SONIOX -> {
                if (msg.has("error_code")) return end(false, msg.optInt("error_code"))
                soniox.update(msg, listener)
                if (msg.optBoolean("finished")) {
                    if (checkingKey) connected()
                    end(checkingKey || done != null)
                }
            }
            LiveSpeech.FISH -> when (msg.getString("type")) {
                "session_started" -> {
                    check(msg.optString("model", engine.model) == engine.model)
                    connected()
                }
                "draft" -> listener.onPartial(msg.getString("text"))
                "committed" -> listener.onCommitted(msg.getString("text"))
                "session_done" -> end(done != null)
                "error" -> end(false, msg.optInt("code"), msg.optString("error_type"))
            }
            LiveSpeech.AIRCAPS -> when (msg.getString("type")) {
                "ready" -> connected()
                "transcript" -> if (msg.getBoolean("is_final")) listener.onCommitted(msg.getString("text"))
                    else listener.onPartial(msg.getString("text"))
                "finished" -> end(done != null)
                "error", "provider_error" -> end(false)
            }
        }
    }

    private fun ordered(write: () -> Boolean) {
        if (ready) check(write()) else pending.addLast(write)
    }

    override fun send(pcm: ByteArray) {
        if (pcm.isEmpty()) return
        val data = pcm.toByteString()
        post {
            if (done == null) ordered {
                socket.send(if (engine == LiveSpeech.FISH) FishFrames.frame("audio", data) else data)
                    .also { if (it) sent += data.size }
            }
        }
    }

    override fun commit() = post {
        if (done == null) ordered {
            if (engine == LiveSpeech.FISH) socket.send(FishFrames.frame("finalize"))
            else socket.send("""{"type":"finalize"}""")
        }
    }

    override fun finish(onDone: () -> Unit) {
        // Even a failed connection must release CloudStream's pause/finish barrier.
        try {
            queue.execute {
                if (ended || cancelled) { onDone(); return@execute }
                done = onDone
                try {
                    queue.schedule({ end(false) }, finishMs, TimeUnit.MILLISECONDS)
                    ordered {
                        when (engine) {
                            LiveSpeech.FISH -> socket.send(FishFrames.frame("audio_done"))
                            LiveSpeech.AIRCAPS -> socket.send("""{"type":"finish"}""")
                            LiveSpeech.SONIOX -> socket.send("") // empty binary frames are just audio
                        }
                    }
                } catch (_: Exception) { end(false) }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) { onDone() }
    }

    override fun cancel() {
        cancelled = true
        try { queue.execute { end(false) } } catch (_: java.util.concurrent.RejectedExecutionException) { }
    }

    private fun failure(status: Int?, reason: String?): String {
        val provider = engine.label
        return when (status) {
            401 -> "$provider rejected the API key"
            402 -> if (engine == LiveSpeech.FISH && reason == "api_key_spend_limit_exceeded")
                "Fish Audio key reached its spending limit" else "$provider is out of API credit"
            403 -> if (engine == LiveSpeech.FISH)
                "Fish Audio denied speech access. Check the key’s stt:write permission."
                else "$provider denied access to this model"
            429 -> "$provider is busy or at its request limit"
            400 -> "$provider rejected the speech configuration"
            else -> "$provider speech unavailable. Check the connection."
        }
    }

    private fun end(success: Boolean, status: Int? = null, reason: String? = null) {
        if (ended) return
        ended = true
        allIn = success
        pending.clear()
        queue.shutdown()
        if (::socket.isInitialized) {
            if (success) socket.close(1000, null) else socket.cancel()
        }
        val audioMs = sent / 32
        val sessionMs = if (opened == 0L) 0 else (System.nanoTime() - opened) / 1_000_000
        if (!cancelled && done == null) listener.onError(failure(status, reason))
        done?.invoke()
        if (sent > 0) usage(audioMs, sessionMs)
    }
}
