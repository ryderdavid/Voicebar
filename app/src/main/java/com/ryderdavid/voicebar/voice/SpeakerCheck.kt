package com.ryderdavid.voicebar.voice

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/**
 * voicebar-332, an experiment: "Speaker check". When a dictation ends, its recording goes to
 * ElevenLabs Scribe with a few seconds of the user's own voice (the sample from recording the
 * voiceprint, [VoiceReference]) in front, and Scribe labels who said each word. Whichever label the
 * sample got is the user; only the words with that label are kept, and they go on to the cleanup.
 * Blocking. Returns the user's words, or null with [problem] set, and then the dictation goes on as
 * heard live, so nothing is lost.
 */
open class SpeakerCheck(private val key: String, reference: ByteArray, private val http: OkHttpClient) {
    val service = "ElevenLabs speaker check"
    @Volatile var problem: String? = null
        protected set
    /** For the log: the words dropped as someone else's. */
    @Volatile var dropped: String = ""
        protected set

    private val reference = reference.copyOf(minOf(reference.size, REFERENCE_SECONDS * BYTES_PER_SECOND) and 1.inv())

    open fun filter(pcm: ByteArray): String? {
        problem = null; dropped = ""
        val gap = ByteArray(GAP_SECONDS * BYTES_PER_SECOND)
        val body = reference + gap + pcm
        val refEnd = reference.size.toDouble() / BYTES_PER_SECOND
        val wav = VoiceCorpus.header(body.size.toLong()) + body
        val form = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("model_id", "scribe_v2")
            .addFormDataPart("diarize", "true")
            .addFormDataPart("timestamps_granularity", "word")
            .addFormDataPart("tag_audio_events", "false")
            .addFormDataPart("file", "dictation.wav", wav.toRequestBody("audio/wav".toMediaType()))
            .build()
        val req = Request.Builder().url(URL).header("xi-api-key", key).post(form).build()
        val text = runCatching {
            http.newCall(req).execute().use { r ->
                val s = r.body?.string().orEmpty()
                if (!r.isSuccessful) { problem = "ElevenLabs said ${r.code}"; return null }
                s
            }
        }.getOrElse { problem = "no answer from ElevenLabs (${it.javaClass.simpleName})"; return null }
        val kept = runCatching { keep(words(JSONObject(text)), refEnd) }.getOrElse { problem = "couldn't read ElevenLabs' answer"; return null }
        if (kept.problem != null) { problem = kept.problem; return null }
        dropped = kept.dropped
        return kept.text
    }

    data class Word(val text: String, val start: Double, val end: Double, val speaker: String?)

    /** [text]: the user's words; [dropped]: everyone else's; or [problem]. */
    data class Kept(val text: String, val dropped: String, val problem: String? = null)

    companion object {
        const val URL = "https://api.elevenlabs.io/v1/speech-to-text"
        /** How much of the voice sample goes in front: enough for Scribe to know the voice. */
        const val REFERENCE_SECONDS = 10
        /** Silence between the sample and the dictation, so no word straddles the two. */
        const val GAP_SECONDS = 1
        private const val BYTES_PER_SECOND = MicRecorder.SAMPLE_RATE * 2

        fun words(json: JSONObject): List<Word> {
            val a = json.optJSONArray("words") ?: return emptyList()
            return (0 until a.length()).map { a.getJSONObject(it) }.filter { it.optString("type", "word") == "word" }
                .map { Word(it.getString("text"), it.optDouble("start"), it.optDouble("end"), it.optString("speaker_id").ifBlank { null }) }
        }

        /**
         * The words after the voice sample ([refEnd] seconds) said by whoever said the sample. A
         * sample nobody was heard in, or heard as more than one voice, gives a problem instead.
         */
        fun keep(words: List<Word>, refEnd: Double): Kept {
            val sample = words.filter { (it.start + it.end) / 2 < refEnd }
            val votes = sample.groupingBy { it.speaker }.eachCount()
            val me = votes.maxByOrNull { it.value }?.key
                ?: return Kept("", "", "the voice sample wasn't heard")
            if (votes.getValue(me) < sample.size * 0.8) return Kept("", "", "the voice sample sounded like more than one voice")
            val after = words.filter { (it.start + it.end) / 2 >= refEnd }
            val (mine, theirs) = after.partition { it.speaker == me }
            if (mine.isEmpty()) return Kept("", theirs.joinToString(" ") { it.text }, "none of the dictation sounded like the voice sample")
            return Kept(mine.joinToString(" ") { it.text }, theirs.joinToString(" ") { it.text })
        }
    }
}
