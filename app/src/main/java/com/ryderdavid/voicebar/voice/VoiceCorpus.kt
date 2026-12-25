package com.ryderdavid.voicebar.voice

import android.content.Context
import com.ryderdavid.voicebar.Prefs
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * voicebar-332: "Save my dictation audio", an experiment. Each dictation's microphone audio, as the
 * microphone heard it (before any filter), is saved as a WAV file with a small JSON note beside it:
 * when, which microphone setting and filters were on, what was heard and what was typed. Up to
 * [CAP_SECONDS] in all; past that nothing more is saved. The files live in the app's own folder on
 * the phone's storage (Android/data/com.ryderdavid.voicebar/files/voice-corpus), where a computer
 * on USB or adb can copy them; other apps can't read them, and nothing is sent anywhere.
 */
object VoiceCorpus {
    const val CAP_SECONDS = 5 * 3600L
    /** Shorter than this (a tap on the mic and nothing said) isn't kept. */
    private const val MIN_SECONDS = 1.0
    private const val BYTES_PER_SECOND = MicRecorder.SAMPLE_RATE * 2

    fun enabled(context: Context) = Prefs.get(context).getBoolean(Prefs.SAVE_AUDIO, false)

    fun dir(context: Context): File? = context.getExternalFilesDir("voice-corpus")

    private fun wavs(context: Context) = dir(context)?.listFiles { f -> f.extension == "wav" }.orEmpty()

    /** Seconds of audio saved so far. */
    fun seconds(context: Context): Long = wavs(context).sumOf { (it.length() - 44).coerceAtLeast(0) } / BYTES_PER_SECOND

    fun count(context: Context) = wavs(context).size

    fun clear(context: Context) { dir(context)?.listFiles()?.forEach { it.delete() } }

    private val lock = Any()
    private var current: Writer? = null
    /** The note of the dictation that just ended, waiting for its text. */
    private var lastNote: File? = null
    /** The note of the last dictation typed, and what was last written as kept in it (voicebar-495c.10). */
    private var typedNote: File? = null
    private var keptWritten: String? = null

    /** A writer for a dictation starting now, or null when the setting is off or the cap is reached. */
    fun open(context: Context): Writer? = synchronized(lock) {
        current?.close()
        current = null
        if (!enabled(context)) return null
        if (seconds(context) >= CAP_SECONDS) {
            com.ryderdavid.voicebar.AppLog.log("corpus", "not saved: ${CAP_SECONDS / 3600} hours already saved")
            return null
        }
        val d = dir(context) ?: return null
        val name = SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.US).format(Date())
        val meta = JSONObject()
            .put("started", System.currentTimeMillis())
            .put("mic", MicRecorder.sourceName(context))
            .put("voxlock", VoxLock.active(context))
            .put("engine", Prefs.get(context).getString(Prefs.SPEECH_ENGINE, Prefs.ENGINE_ELEVENLABS))
        return runCatching { Writer(File(d, "$name.wav"), File(d, "$name.json"), meta) }.getOrNull().also { current = it }
    }

    /** The microphone stopped: the file is finished (the text comes later, through [note]). */
    fun close(): Unit = synchronized(lock) {
        val w = current ?: return
        current = null
        lastNote = if (w.close()) w.note else null
    }

    /** What the dictation that just ended was heard as, and what was typed. */
    fun note(heard: String?, typed: String?): Unit = synchronized(lock) {
        val f = lastNote ?: return
        lastNote = null
        typedNote = f; keptWritten = null
        runCatching {
            val j = JSONObject(f.readText())
            heard?.let { j.put("heard", it) }
            typed?.let { j.put("typed", it) }
            f.writeText(j.toString(1))
        }
    }

    /**
     * voicebar-495c.10: what the last dictation typed was left as in the field after the user's own fixes
     * ("kept" beside "typed"), so a comparison is scored against what they actually kept.
     */
    fun kept(text: String): Unit = synchronized(lock) {
        val f = typedNote ?: return
        if (text == keptWritten) return
        keptWritten = text
        runCatching {
            val j = JSONObject(f.readText())
            j.put("kept", text)
            f.writeText(j.toString(1))
        }
    }

    /** One dictation's WAV (16 kHz, 16-bit mono), its sizes filled in when it's closed. */
    class Writer(private val wav: File, val note: File, private val meta: JSONObject) {
        private val raf = RandomAccessFile(wav, "rw").apply { setLength(0); write(header(0)) }
        private var bytes = 0L
        private var closed = false

        @Synchronized fun write(pcm: ByteArray) {
            if (closed) return
            runCatching { raf.write(pcm); bytes += pcm.size }
        }

        /** True when the file was kept. */
        @Synchronized fun close(): Boolean {
            if (closed) return false
            closed = true
            return runCatching {
                raf.seek(0); raf.write(header(bytes)); raf.close()
                val seconds = bytes.toDouble() / BYTES_PER_SECOND
                if (seconds < MIN_SECONDS) { wav.delete(); return false }
                meta.put("seconds", seconds)
                note.writeText(meta.toString(1))
                true
            }.getOrElse { runCatching { raf.close() }; wav.delete(); false }
        }
    }

    /** A 44-byte WAV header for [data] bytes of 16 kHz 16-bit mono PCM. */
    fun header(data: Long): ByteArray {
        val rate = MicRecorder.SAMPLE_RATE
        val b = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()); b.putInt((36 + data).toInt()); b.put("WAVE".toByteArray())
        b.put("fmt ".toByteArray()); b.putInt(16); b.putShort(1); b.putShort(1)
        b.putInt(rate); b.putInt(rate * 2); b.putShort(2); b.putShort(16)
        b.put("data".toByteArray()); b.putInt(data.toInt())
        return b.array()
    }
}

/** The microphone, with each dictation's audio also saved when "Save my dictation audio" is on. */
class CorpusAudioSource(private val context: Context, private val inner: AudioSource) : AudioSource {
    override fun start(onChunk: (ByteArray) -> Unit, onLevel: (Float) -> Unit): Boolean {
        val w = VoiceCorpus.open(context)
        val ok = inner.start(onChunk = { pcm -> w?.write(pcm); onChunk(pcm) }, onLevel = onLevel)
        if (!ok) VoiceCorpus.close()
        return ok
    }

    override fun stop() {
        inner.stop()
        VoiceCorpus.close()
    }
}

/**
 * A clean sample of the user's voice: the raw microphone audio from recording the voiceprint, up to
 * [MAX_SECONDS]. The speaker check sends it ahead of a dictation so the service can tell which
 * voice is the user's; VoxLock learns the voice from it.
 */
object VoiceReference {
    const val MAX_SECONDS = 30
    fun file(context: Context) = File(context.getExternalFilesDir(null) ?: context.filesDir, "voice-reference.wav")

    fun has(context: Context) = file(context).exists()

    /** 16 kHz 16-bit mono PCM, without the header; null when there's none. */
    fun pcm(context: Context): ByteArray? = runCatching { file(context).readBytes().let { it.copyOfRange(44, it.size) } }.getOrNull()

    fun save(context: Context, pcm: ByteArray) {
        val n = minOf(pcm.size, MAX_SECONDS * MicRecorder.SAMPLE_RATE * 2) and 1.inv()
        runCatching { file(context).writeBytes(VoiceCorpus.header(n.toLong()) + pcm.copyOf(n)) }
    }

    fun forget(context: Context) { file(context).delete() }
}
