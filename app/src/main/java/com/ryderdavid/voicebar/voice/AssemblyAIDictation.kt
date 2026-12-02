package com.ryderdavid.voicebar.voice

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/**
 * Finishes a dictation from its recording instead of its live transcript: opt-in, because the audio
 * itself leaves the phone (voicebar-6z8). Blocking. Returns the finished text, or null with [problem]
 * set; a null always means the dictation goes on the usual way, so nothing is lost.
 */
interface AudioFinalizer {
    /** Who finishes it, as the user knows it, for messages. */
    val service: String
    /** Why the last [finish] returned null, in a few plain words. */
    val problem: String?
    /**
     * [pcm]: the whole recording (16 kHz, 16-bit mono little-endian). [heard]: what the live
     * recognizer heard, captured independently, which the result is checked against.
     */
    fun finish(pcm: ByteArray, heard: String): String?
}

/**
 * The recording of one dictation, held in memory only while it's spoken and finished, and capped:
 * past [maxBytes] it's dropped (the provider must never get part of what was said) and nothing more
 * is kept. Never written anywhere. Thread-safe: the microphone thread adds, the main thread takes.
 */
class RecordingBuffer(private val maxBytes: Int = MAX_BYTES) {
    private var out: ByteArrayOutputStream? = ByteArrayOutputStream()
    @Volatile var overflowed = false
        private set

    @Synchronized fun add(pcm: ByteArray) {
        val o = out ?: return
        if (o.size() + pcm.size > maxBytes) { overflowed = true; out = null; return }
        o.write(pcm)
    }

    /** The whole recording, or null when it overflowed or was dropped; the buffer is emptied either way. */
    @Synchronized fun take(): ByteArray? {
        val o = out
        out = null
        return if (overflowed) null else o?.toByteArray()
    }

    @Synchronized fun drop() { out = null }

    companion object {
        /** 120 s of 16 kHz 16-bit mono: ~3.8 MB, the longest dictation sent (longer goes the usual way). */
        const val MAX_BYTES = 120 * MicRecorder.SAMPLE_RATE * 2
    }
}

/**
 * AssemblyAI's Dictation API, kept pure so it can be tested. Contract from the official docs
 * (assemblyai.com/docs/dictation, "Transcribing a finished recording" and "Error handling"):
 * `POST https://dictation.assemblyai.com/v1/transcribe`, the raw API key in `Authorization` (no
 * Bearer), a multipart body with a `config` JSON part and an `audio` part (`audio/wav` here). A 200
 * carries `text` (verbatim, never altered), `llm_response` (the rewrite, null when it failed) and
 * `llm_error` (why, e.g. "timeout"); errors carry `detail` or `error`.
 */
object AssemblyAIDictationProtocol {
    const val SERVICE = "AssemblyAI"
    const val URL = "https://dictation.assemblyai.com/v1/transcribe"

    /** A WAV file (RIFF, PCM) around 16-bit mono [pcm] at [sampleRate]. */
    fun wav(pcm: ByteArray, sampleRate: Int = MicRecorder.SAMPLE_RATE): ByteArray {
        val out = ByteArrayOutputStream(44 + pcm.size)
        fun int(v: Int) { out.write(v and 0xff); out.write((v shr 8) and 0xff); out.write((v shr 16) and 0xff); out.write((v shr 24) and 0xff) }
        fun short(v: Int) { out.write(v and 0xff); out.write((v shr 8) and 0xff) }
        out.write("RIFF".toByteArray(Charsets.US_ASCII)); int(36 + pcm.size)
        out.write("WAVE".toByteArray(Charsets.US_ASCII))
        out.write("fmt ".toByteArray(Charsets.US_ASCII)); int(16); short(1); short(1); int(sampleRate); int(sampleRate * 2); short(2); short(16)
        out.write("data".toByteArray(Charsets.US_ASCII)); int(pcm.size)
        out.write(pcm)
        return out.toByteArray()
    }

    /** The default cleanup, nothing else set: `{}`. Config first, then the audio. */
    fun body(pcm: ByteArray): MultipartBody = MultipartBody.Builder()
        .setType(MultipartBody.FORM)
        .addFormDataPart("config", null, "{}".toRequestBody("application/json".toMediaType()))
        .addFormDataPart("audio", "dictation.wav", wav(pcm).toRequestBody("audio/wav".toMediaType()))
        .build()

    data class Reply(val text: String, val polished: String?, val llmError: String?, val sessionId: String?)

    /** A 200's body, or null when it isn't the documented shape (no `text`). */
    fun parse(body: String?): Reply? = runCatching {
        val o = JSONObject(body ?: return null)
        if (!o.has("text") || o.isNull("text")) return null
        fun str(k: String) = if (o.isNull(k)) null else o.optString(k).ifBlank { null }
        Reply(o.getString("text"), str("llm_response"), str("llm_error"), str("session_id"))
    }.getOrNull()

    /** An error body's message: `detail` first, else `error` (the docs' two shapes). */
    fun errorMessage(body: String?): String? = runCatching {
        val o = JSONObject(body ?: return null)
        (o.optString("detail").ifBlank { null } ?: o.optString("error").ifBlank { null })?.take(120)
    }.getOrNull()

    /**
     * The text to type for [reply], or null and why not. Taken only when the rewrite came back
     * whole, AssemblyAI's own transcript kept what the live recognizer [heard] (it can't have missed
     * part of the dictation), and the rewrite leaves out nothing of either beyond what a cleanup may
     * drop ([ClaudeCleanupRequest.rejection]: [CleanupGuard] plus the length check).
     */
    fun accept(reply: Reply, heard: String): Pair<String?, String?> {
        reply.llmError?.let { return null to "$SERVICE's cleanup failed ($it)" }
        val polished = reply.polished?.trim()?.ifBlank { null } ?: return null to "$SERVICE gave no cleaned text"
        if (reply.text.isBlank()) return null to "$SERVICE heard nothing"
        CleanupGuard.problem(reply.text, "", heard)?.let { return null to "$SERVICE's transcript $it" }
        ClaudeCleanupRequest.rejection(polished, "", heard, SERVICE)?.let { return null to it }
        ClaudeCleanupRequest.rejection(polished, "", reply.text, SERVICE)?.let { return null to "$it (of its own transcript)" }
        return polished to null
    }
}

class AssemblyAIDictation(
    private val apiKey: String,
    private val client: OkHttpClient,
    private val url: String = AssemblyAIDictationProtocol.URL,
) : AudioFinalizer {
    override val service = AssemblyAIDictationProtocol.SERVICE
    @Volatile override var problem: String? = null
        private set

    override fun finish(pcm: ByteArray, heard: String): String? {
        problem = null
        if (pcm.isEmpty() || heard.isBlank()) { problem = "nothing to send to $service"; return null }
        val request = Request.Builder().url(url)
            .header("Authorization", apiKey) // the raw key, no "Bearer" (per the docs)
            .post(AssemblyAIDictationProtocol.body(pcm))
            .build()
        return client.newCall(request).execute().use { response ->
            val body = response.body?.string()
            if (!response.isSuccessful) {
                problem = "$service answered ${response.code}" + (AssemblyAIDictationProtocol.errorMessage(body)?.let { ": $it" } ?: "")
                return null
            }
            val reply = AssemblyAIDictationProtocol.parse(body)
                ?: run { problem = "$service's reply wasn't readable"; return null }
            val (text, why) = AssemblyAIDictationProtocol.accept(reply, heard)
            if (why != null) {
                problem = why
                com.ryderdavid.voicebar.AppLog.log("cleanup", "$service's text not used ($why, session ${reply.sessionId ?: "?"}): " +
                    com.ryderdavid.voicebar.AppLog.excerpt(reply.polished ?: reply.text))
            }
            text
        }
    }
}
