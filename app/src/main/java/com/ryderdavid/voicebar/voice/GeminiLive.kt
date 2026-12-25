package com.ryderdavid.voicebar.voice

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * voicebar-495c.3: Gemini Transcribe Live (gemini-transcribe-live-1) over the Live API WebSocket.
 * Speech only: the model transcribes what it hears and says nothing back.
 */
object GeminiLiveProtocol {
    const val MODEL = "gemini-transcribe-live-1"
    private const val PATH = "/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"

    enum class Mode { VERBATIM, SMART }

    /** The key goes in the query, as the Live API asks; it never reaches the log ([redact]). */
    fun url(base: String, key: String) = "$base$PATH?key=" + java.net.URLEncoder.encode(key, "UTF-8")

    fun redact(url: String) = url.replace(Regex("key=[^&]*"), "key=…")

    /**
     * The first message. Activity detection is ours ([activityStart], [activityEnd]): the audio
     * arrives with its pauses trimmed ([CloudStream]), so the server couldn't hear them anyway.
     */
    fun setup(vocabulary: List<String>, mode: Mode = Mode.VERBATIM, languages: List<String> = listOf("en-US")): String {
        val transcription = JSONObject()
            .put("languageCodes", JSONArray(languages))
            .put("mode", mode.name)
        val terms = vocabulary.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(MAX_VOCABULARY)
        if (terms.isNotEmpty()) transcription.put("customVocabulary", JSONArray(terms))
        return JSONObject().put("setup", JSONObject()
            .put("model", "models/$MODEL")
            .put("generationConfig", JSONObject().put("responseModalities", JSONArray(listOf("TEXT"))))
            .put("realtimeInputConfig", JSONObject().put("automaticActivityDetection", JSONObject().put("disabled", true)))
            .put("inputAudioTranscription", transcription)
        ).toString()
    }

    fun audio(pcm: ByteArray): String = JSONObject().put("realtimeInput", JSONObject().put("audio", JSONObject()
        .put("data", java.util.Base64.getEncoder().encodeToString(pcm))
        .put("mimeType", "audio/pcm;rate=${MicRecorder.SAMPLE_RATE}"))).toString()

    fun activityStart(): String = JSONObject().put("realtimeInput", JSONObject().put("activityStart", JSONObject())).toString()
    fun activityEnd(): String = JSONObject().put("realtimeInput", JSONObject().put("activityEnd", JSONObject())).toString()

    sealed interface Event {
        data object Ready : Event
        /** Words still being heard: replaces the last interim. */
        data class Interim(val text: String) : Event
        /** A stretch of words, final. */
        data class Final(val text: String) : Event
        /**
         * The turn ([activityEnd]) is done: everything in it has come back. The service says so with
         * `voiceActivity: ACTIVITY_END`, after the turn's final text (seen 2026-12-15); `turnComplete`
         * is read too, in case.
         */
        data object TurnComplete : Event
        /** The server will close the connection soon (its time limit). */
        data class GoAway(val timeLeft: String) : Event
        data class Error(val message: String) : Event
        data object Other : Event
    }

    /** One server message may carry several things (a final and the turn's end): all of them, in order. */
    fun parse(text: String): List<Event> {
        val j = runCatching { JSONObject(text) }.getOrNull() ?: return listOf(Event.Other)
        val out = ArrayList<Event>()
        if (j.has("setupComplete")) out += Event.Ready
        j.optJSONObject("serverContent")?.let { c ->
            c.optJSONObject("interimInputTranscription")?.let { out += Event.Interim(it.optString("text")) }
            c.optJSONObject("inputTranscription")?.let { out += Event.Final(it.optString("text")) }
            if (c.optBoolean("turnComplete")) out += Event.TurnComplete
        }
        if (j.optJSONObject("voiceActivity")?.optString("type") == "ACTIVITY_END") out += Event.TurnComplete
        j.optJSONObject("goAway")?.let { out += Event.GoAway(it.optString("timeLeft")) }
        j.optJSONObject("error")?.let { out += Event.Error(it.optString("message").ifBlank { it.toString() }) }
        return out.ifEmpty { listOf(Event.Other) }
    }

    /** What a close or failure means for the person dictating. */
    fun describe(code: Int?, reason: String?): String = when {
        code == 401 || code == 403 -> "Gemini rejected the API key"
        reason?.contains("API key", ignoreCase = true) == true -> "Gemini rejected the API key"
        code == 429 || reason?.contains("quota", ignoreCase = true) == true -> "Gemini's quota is used up"
        code == null -> "Can't reach the speech service"
        else -> "Gemini speech error $code"
    }

    const val MAX_VOCABULARY = 100
}

/**
 * Speech to text with Gemini Transcribe Live. Audio goes out in about 100 ms pieces ([CHUNK_BYTES]).
 * A turn starts with the first audio after a pause and ends at [commit], at [finish], or once no audio
 * has come for [pauseMs] (the pauses are trimmed out before here, so the audio simply stops). Each turn
 * comes back as one committed text. Run inside [CloudStream], which trims pauses and replaces the
 * connection before the service's 10-minute limit.
 */
class GeminiLiveTranscriber(
    private val apiKey: String,
    private val client: OkHttpClient,
    private val vocabulary: List<String> = emptyList(),
    private val mode: GeminiLiveProtocol.Mode = GeminiLiveProtocol.Mode.VERBATIM,
    private val baseUrl: String = "wss://generativelanguage.googleapis.com",
    private val pauseMs: Long = PAUSE_COMMIT_MS,
    private val finishTimeoutMs: Long = 3_000,
    /** Told how much audio (ms) was streamed, once the session ends: for the usage estimate. */
    private val onAudio: ((Long) -> Unit)? = null,
    private val log: (String) -> Unit = { com.ryderdavid.voicebar.AppLog.log("speech", it) },
) : Transcriber {
    private val lock = Any()
    private var listener: Transcriber.Listener? = null
    private var socket: WebSocket? = null
    private val startedAt = System.nanoTime()
    @Volatile private var ready = false
    private var heardAny = false
    /** Audio waiting to fill a ~100 ms piece. */
    private val buffer = java.io.ByteArrayOutputStream()
    /** A turn is open (activityStart sent, no activityEnd yet). */
    private var inTurn = false
    /** Turns ended whose text hasn't all come back. */
    private var turnsOut = 0
    /** This turn's final pieces so far, and the words still being heard. */
    private val finals = ArrayList<String>()
    private var interim = ""
    private var finishing = false
    private var onDone: (() -> Unit)? = null
    private val done = AtomicBoolean(false)
    private var audioBytes = 0L
    private val timer = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "voicebar-gemini-timer").apply { isDaemon = true } }
    private var pauseTimer: ScheduledFuture<*>? = null

    override fun start(listener: Transcriber.Listener) {
        this.listener = listener
        val request = Request.Builder().url(GeminiLiveProtocol.url(baseUrl, apiKey)).build()
        // OkHttp queues what's sent before the socket opens: the setup goes first, audio after it
        val ws = client.newWebSocket(request, object : WebSocketListener() {
            // each step logged, to see where a slow start is stuck: the socket, or the answer to the setup
            override fun onOpen(webSocket: WebSocket, response: Response) {
                log("Gemini socket open in ${since()} ms (HTTP ${response.code}), waiting for the setup's answer")
            }

            override fun onMessage(webSocket: WebSocket, text: String) = received(text)

            // the Live API sends its JSON in binary frames (setupComplete, transcripts and all): read as UTF-8
            override fun onMessage(webSocket: WebSocket, bytes: okio.ByteString) = received(bytes.utf8())

            private fun received(text: String) {
                if (!ready) log("Gemini first message in ${since()} ms: ${text.take(80).replace('\n', ' ')}")
                handle(text)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                // thrown away by us (cancel): the line dropping after that isn't a failure, and isn't logged as one
                if (done.get() && !finishingNow()) return
                log("Gemini failed after ${since()} ms (ready=$ready): ${response?.code ?: t.javaClass.simpleName} ${t.message.orEmpty().take(120)}")
                if (finishingNow()) { complete(); return }
                if (done.get()) return
                listener.onError(GeminiLiveProtocol.describe(response?.code, response?.message))
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                if (finishingNow()) { complete(); return }
                if (done.get()) return
                log("Gemini closed the connection: $code ${reason.take(120)}")
                listener.onError(if (code == 1000) "The speech service closed the connection" else GeminiLiveProtocol.describe(code, reason))
            }
        })
        synchronized(lock) { socket = ws }
        ws.send(GeminiLiveProtocol.setup(vocabulary, mode))
    }

    private fun finishingNow() = synchronized(lock) { finishing }

    private fun handle(text: String) {
        val l = listener ?: return
        for (e in GeminiLiveProtocol.parse(text)) when (e) {
            GeminiLiveProtocol.Event.Ready -> {
                ready = true
                log("Gemini connected in ${since()} ms")
                com.ryderdavid.voicebar.ProviderIcons.listening = com.ryderdavid.voicebar.ProviderIcons.GEMINI
                l.onReady()
            }
            is GeminiLiveProtocol.Event.Interim -> {
                val shown = synchronized(lock) { interim = e.text.trim(); current() }
                firstWords(shown)
                l.onPartial(shown)
            }
            is GeminiLiveProtocol.Event.Final -> {
                val shown = synchronized(lock) {
                    e.text.trim().takeIf { it.isNotEmpty() }?.let { finals += it }
                    interim = ""
                    current()
                }
                firstWords(shown)
                l.onPartial(shown)
            }
            GeminiLiveProtocol.Event.TurnComplete -> {
                val (said, last) = synchronized(lock) {
                    // a second end for a turn already ended (ACTIVITY_END and turnComplete both): nothing to say
                    if (turnsOut == 0 && finals.isEmpty() && interim.isBlank()) return@synchronized null to false
                    val s = current()
                    finals.clear(); interim = ""
                    if (turnsOut > 0) turnsOut--
                    s to (finishing && turnsOut == 0 && !inTurn)
                }
                if (said != null) l.onCommitted(said)
                if (last) complete(clean = true)
            }
            is GeminiLiveProtocol.Event.GoAway -> log("Gemini will close the connection in ${e.timeLeft}")
            is GeminiLiveProtocol.Event.Error -> {
                log("Gemini error: ${e.message.take(200)}")
                if (finishingNow()) complete() else if (!done.get()) l.onError(GeminiLiveProtocol.describe(null, e.message))
            }
            GeminiLiveProtocol.Event.Other -> Unit
        }
    }

    private fun current() = (finals + listOfNotNull(interim.ifBlank { null })).joinToString(" ")

    private fun firstWords(shown: String) {
        if (heardAny || shown.isBlank()) return
        heardAny = true
        log("first words back ${since()} ms after the tap")
    }

    override fun send(pcm: ByteArray) {
        synchronized(lock) {
            if (finishing || done.get()) return
            val ws = socket ?: return
            // the keep-alive in a long pause (all silence): it goes as it is, outside any turn
            if (!inTurn && pcm.all { it == 0.toByte() }) { if (ws.send(GeminiLiveProtocol.audio(pcm))) audioBytes += pcm.size; return }
            if (!inTurn) { inTurn = true; ws.send(GeminiLiveProtocol.activityStart()) }
            buffer.write(pcm)
            if (buffer.size() >= CHUNK_BYTES) flushLocked(ws)
            // audio stopped coming for a moment: a pause, so the turn ends there
            pauseTimer?.cancel(false)
            pauseTimer = runCatching { timer.schedule({ endTurn("pause") }, pauseMs, TimeUnit.MILLISECONDS) }.getOrNull()
        }
    }

    private fun flushLocked(ws: WebSocket) {
        if (buffer.size() == 0) return
        val bytes = buffer.toByteArray()
        buffer.reset()
        if (ws.send(GeminiLiveProtocol.audio(bytes))) audioBytes += bytes.size
    }

    /** The open turn ends: what's buffered goes, then the end; its text comes back as one commit. */
    private fun endTurn(why: String): Boolean = synchronized(lock) {
        pauseTimer?.cancel(false); pauseTimer = null
        if (!inTurn) return false
        val ws = socket ?: return false
        flushLocked(ws)
        ws.send(GeminiLiveProtocol.activityEnd())
        inTurn = false
        turnsOut++
        true
    }

    override fun commit() { if (!endTurn("commit")) synchronized(lock) { listener }?.onCommitSkipped() }

    @Volatile override var allIn = false
        private set

    override fun finish(onDone: () -> Unit) {
        val waiting = synchronized(lock) {
            if (done.get()) return
            this.onDone = onDone
            endTurn("finish")
            finishing = true
            turnsOut > 0
        }
        if (!waiting) { complete(clean = true); return }
        // the last words may still be on their way: wait for them, not forever
        runCatching { timer.schedule({ complete() }, if (ready) finishTimeoutMs else NOT_READY_WAIT_MS, TimeUnit.MILLISECONDS) }
            .onFailure { complete() }
    }

    private fun since() = (System.nanoTime() - startedAt) / 1_000_000

    /** [clean]: every turn's text came back (not a timeout or an error). */
    private fun complete(clean: Boolean = false) {
        if (!done.compareAndSet(false, true)) return
        if (clean) allIn = true
        val (ws, ms, cb) = synchronized(lock) {
            Triple(socket, audioBytes * 1000 / (MicRecorder.SAMPLE_RATE * 2L), onDone.also { onDone = null })
        }
        log("Gemini ended (${since()} ms, sent ${"%.1f".format(ms / 1000f)} s of audio" + if (heardAny) ")" else ", no words back)")
        ws?.close(1000, null)
        timer.shutdown()
        if (ms > 0) onAudio?.invoke(ms)
        cb?.invoke()
    }

    override fun cancel() {
        if (!done.compareAndSet(false, true)) return
        val (ws, ms) = synchronized(lock) { socket.also { socket = null } to audioBytes * 1000 / (MicRecorder.SAMPLE_RATE * 2L) }
        timer.shutdownNow()
        ws?.cancel()
        if (ms > 0) onAudio?.invoke(ms)
    }

    companion object {
        /** About 100 ms of 16 kHz 16-bit audio. */
        const val CHUNK_BYTES = MicRecorder.SAMPLE_RATE / 10 * 2
        /**
         * No audio for this long ends the turn. Pauses reach here trimmed to about 0.3 s and then stop,
         * so this is wall time with nothing arriving, after the tail.
         */
        const val PAUSE_COMMIT_MS = 600L
        /** Finishing before the setup was answered: how long the words may take. */
        const val NOT_READY_WAIT_MS = 8_000L
        /** The service closes a session after 10 minutes; [CloudStream] replaces it before then. */
        const val SESSION_LIMIT_MS = 10 * 60_000L
    }
}
