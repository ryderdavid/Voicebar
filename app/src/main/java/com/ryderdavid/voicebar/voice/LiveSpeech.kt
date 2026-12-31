package com.ryderdavid.voicebar.voice

import android.content.Context
import com.ryderdavid.voicebar.Prefs
import com.ryderdavid.voicebar.R
import okhttp3.Request
import okio.ByteString
import org.json.JSONObject
import org.msgpack.core.MessagePack

enum class LiveSpeech(val id: String, val label: String, val model: String, val url: String, val icon: Int) {
    SONIOX("soniox", "Soniox", "stt-rt-v6", "wss://stt-rt.soniox.com/transcribe-websocket", R.drawable.ic_live_soniox),
    FISH("fish", "Fish Audio", "transcribe-stream-2", "wss://api.fish.audio/v1/asr/realtime", R.drawable.ic_live_fish),
    AIRCAPS("aircaps", "AirCaps", "aircaps-live-1", "wss://api.aircaps.com/v1/realtime", R.drawable.ic_live_aircaps);

    val keyName = "${id}_api_key"
    val title get() = when (this) {
        SONIOX -> "Soniox v6"
        FISH -> "Fish Audio Transcribe Stream 2"
        AIRCAPS -> "AirCaps Live-1"
    }

    fun request(key: String, endpoint: String = url): Request =
        Request.Builder().url(endpoint).header("Authorization", "Bearer ${key.trim()}").apply {
            if (this@LiveSpeech == FISH) header("model", model)
        }.build()

    fun hourly(now: Long): Double = when (this) {
        SONIOX -> 0.12
        AIRCAPS -> 0.20
        FISH -> if (now < java.time.Instant.parse("2027-01-01T08:00:00Z").toEpochMilli()) 0.12 else 0.26
    }

    companion object {
        fun selected(context: Context): LiveSpeech? {
            val id = Prefs.get(context).getString(Prefs.SPEECH_ENGINE, null)
            return entries.find { it.id == id }
        }
    }
}

/** Fish speaks MessagePack maps in both directions, including the envelope around PCM. */
internal object FishFrames {
    fun frame(type: String, pcm: ByteString? = null): ByteString = MessagePack.newDefaultBufferPacker().use { p ->
        p.packMapHeader(when {
            type == "config" -> 4
            pcm != null -> 2
            else -> 1
        })
        p.packString("type").packString(type)
        if (type == "config") {
            p.packString("audio").packMapHeader(3)
            p.packString("format").packString("pcm_s16le")
            p.packString("sample_rate").packInt(16000)
            p.packString("channels").packInt(1)
            p.packString("turn_detection").packMapHeader(1).packString("mode").packString("manual")
            p.packString("results").packMapHeader(3)
            p.packString("drafts").packBoolean(true)
            // Fish filters finalized turns by acoustic prominence, not a fixed speaker ID.
            p.packString("diarize").packBoolean(true)
            p.packString("primary_speaker").packBoolean(true)
        }
        if (pcm != null) p.packString("data").packBinaryHeader(pcm.size).writePayload(pcm.toByteArray())
        ByteString.of(*p.toByteArray())
    }

    // Single-user dictation: never pass Fish's speaker or pause markers to the editor or cleaner.
    // Only the bracketed marker goes: the spoken word "pause" is dictation.
    private const val MARK = """(?:<\|speaker:[0-9]+\|>|\[(?:(?:short|medium|long)[ _-])?pause\])"""
    private val markers = Regex("""[ \t]*$MARK(?:[ \t]*$MARK)*[ \t]*([,.;:!?…]*)[ \t]*""", RegexOption.IGNORE_CASE)

    private fun dictation(text: String): String {
        if (!markers.containsMatchIn(text)) return text
        // Punctuation after a marker belongs to the word before it.
        return markers.replace(text) { it.groupValues[1] + " " }.trim()
    }

    fun decode(bytes: ByteString): JSONObject {
        require(bytes.size <= 2_000_000)
        return MessagePack.newDefaultUnpacker(bytes.toByteArray()).use { u ->
            val result = JSONObject()
            repeat(u.unpackMapHeader()) {
                when (val k = u.unpackString()) {
                    "type", "error_type" -> result.put(k, u.unpackString())
                    "text" -> result.put(k, dictation(u.unpackString()))
                    "code" -> result.put(k, u.unpackInt())
                    "config" -> repeat(u.unpackMapHeader()) {
                        if (u.unpackString() == "model") result.put("model", u.unpackString()) else u.skipValue()
                    }
                    else -> u.skipValue()
                }
            }
            result
        }
    }
}

/** Soniox confirms fragments (even pieces of words), not complete sentences. */
internal class SonioxText {
    private val stable = StringBuilder()
    fun update(frame: JSONObject, listener: Transcriber.Listener) {
        val draft = StringBuilder()
        val tokens = frame.optJSONArray("tokens")
        if (tokens != null) for (i in 0 until tokens.length()) {
            val token = tokens.getJSONObject(i)
            val text = token.getString("text")
            when {
                text == "<fin>" || text == "<end>" -> flush(listener)
                token.getBoolean("is_final") -> stable.append(text)
                else -> draft.append(text)
            }
        }
        if (frame.optBoolean("finished")) flush(listener)
        else if (tokens != null && (tokens.length() > 0 || stable.isNotEmpty()))
            listener.onPartial(stable.toString() + draft)
    }

    private fun flush(listener: Transcriber.Listener) {
        if (stable.isNotBlank()) listener.onCommitted(stable.toString())
        else listener.onPartial("")
        stable.clear()
    }
}
