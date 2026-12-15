package com.ryderdavid.voicebar.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

/** Something that captures speech as 16 kHz, 16-bit, mono little-endian PCM. */
interface AudioSource {
    /** [onChunk] gets ~100 ms of PCM; [onLevel] gets a 0..1 loudness for the UI. Both on a background thread. */
    fun start(onChunk: (ByteArray) -> Unit, onLevel: (Float) -> Unit): Boolean
    fun stop()
}

/**
 * The phone's microphone via AudioRecord, read on its own thread. [source] is Android's speech
 * recognition input (the default, unprocessed) or, with "Phone call processing" on, the voice call
 * input, where the phone's own noise suppression and microphone focusing apply (voicebar-332).
 */
class MicRecorder(private val source: Int = MediaRecorder.AudioSource.VOICE_RECOGNITION) : AudioSource {
    @Volatile private var running = false
    private var thread: Thread? = null

    @SuppressLint("MissingPermission") // the caller checks RECORD_AUDIO first
    override fun start(onChunk: (ByteArray) -> Unit, onLevel: (Float) -> Unit): Boolean {
        val minBuffer = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuffer <= 0) return false
        val record = runCatching {
            AudioRecord(
                source, SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, max(minBuffer, CHUNK_BYTES * 4)
            )
        }.getOrNull() ?: return false
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            return false
        }
        val started = runCatching { record.startRecording() }.isSuccess &&
            record.recordingState == AudioRecord.RECORDSTATE_RECORDING
        if (!started) { // e.g. another app holds the microphone
            record.release()
            return false
        }
        running = true
        thread = Thread({
            val buffer = ByteArray(CHUNK_BYTES)
            try {
                while (running) {
                    var filled = 0
                    while (filled < buffer.size && running) {
                        val n = record.read(buffer, filled, buffer.size - filled)
                        if (n < 0) { running = false; break } // the recorder failed; stop rather than spin
                        if (n == 0) break
                        filled += n
                    }
                    if (filled > 0) {
                        val chunk = buffer.copyOf(filled)
                        onLevel(level(chunk))
                        onChunk(chunk)
                    }
                }
            } finally {
                runCatching { record.stop() }
                record.release()
            }
        }, "bubble-mic").apply { start() }
        return true
    }

    override fun stop() {
        running = false
        thread?.join(500)
        thread = null
    }

    companion object {
        const val SAMPLE_RATE = 16000

        fun callProcessing(context: android.content.Context) =
            com.ryderdavid.voicebar.Prefs.get(context).getBoolean(com.ryderdavid.voicebar.Prefs.MIC_CALL_PROCESSING, false)

        /** The microphone as the settings choose it. */
        fun forSettings(context: android.content.Context) = MicRecorder(
            if (callProcessing(context)) MediaRecorder.AudioSource.VOICE_COMMUNICATION else MediaRecorder.AudioSource.VOICE_RECOGNITION)

        fun sourceName(context: android.content.Context) = if (callProcessing(context)) "voice_communication" else "voice_recognition"
        const val CHUNK_BYTES = SAMPLE_RATE * 2 / 10 // 100 ms

        /** Loudness of samples in -1..1, on the same 0..1 scale as [level]. */
        fun level(samples: FloatArray): Float {
            if (samples.isEmpty()) return 0f
            var sum = 0.0
            for (x in samples) sum += x.toDouble() * x
            val db = 20 * log10(sqrt(sum / samples.size).coerceAtLeast(1e-6))
            return ((db + 50) / 40).toFloat().coerceIn(0f, 1f)
        }

        /** Loudness of a PCM chunk mapped to 0..1 (about -50 dBFS to -10 dBFS). */
        fun level(pcm: ByteArray): Float {
            var sum = 0.0
            var i = 0
            while (i + 1 < pcm.size) {
                val s = ((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xff)).toShort().toDouble()
                sum += s * s
                i += 2
            }
            val samples = pcm.size / 2
            if (samples == 0) return 0f
            val rms = sqrt(sum / samples) / 32768.0
            val db = 20 * log10(rms.coerceAtLeast(1e-6))
            return ((db + 50) / 40).toFloat().coerceIn(0f, 1f)
        }
    }
}

/** The microphone as the settings choose it, chosen again at every start (the setting can change in between). */
class LazyMic(private val context: android.content.Context) : AudioSource {
    private var mic: MicRecorder? = null
    override fun start(onChunk: (ByteArray) -> Unit, onLevel: (Float) -> Unit): Boolean {
        mic?.stop()
        return MicRecorder.forSettings(context).also { mic = it }.start(onChunk, onLevel)
    }
    override fun stop() { mic?.stop(); mic = null }
}

/**
 * voicebar-495c: for measuring on the phone without talking. When a 16 kHz 16-bit mono WAV has been
 * pushed over adb to the app's own storage (`Android/data/<package>/files/replay/`), the next dictation
 * reads the oldest such file in place of the microphone, at real-time speed, then deletes it. Nothing
 * else can write there (it's the app's own folder; adb can), and with the folder empty this is the
 * microphone as always.
 */
class ReplayOrMic(private val context: android.content.Context, private val mic: AudioSource) : AudioSource {
    @Volatile private var playing: Thread? = null
    private var usingMic = false

    override fun start(onChunk: (ByteArray) -> Unit, onLevel: (Float) -> Unit): Boolean {
        val file = dir(context)?.listFiles { f -> f.name.endsWith(".wav") }?.minByOrNull { it.lastModified() }
        if (file == null) { usingMic = true; return mic.start(onChunk, onLevel) }
        usingMic = false
        val pcm = runCatching { file.readBytes().let { it.copyOfRange(44, it.size) } }.getOrNull()
        file.delete()
        if (pcm == null) return false
        com.ryderdavid.voicebar.AppLog.log("dictation", "replaying ${file.name} (${"%.1f".format(pcm.size / 32000f)} s) in place of the microphone")
        playing = Thread({
            val chunk = MicRecorder.SAMPLE_RATE / 10 * 2
            val t0 = System.nanoTime()
            var at = 0
            while (at < pcm.size && !Thread.currentThread().isInterrupted) {
                val piece = pcm.copyOfRange(at, minOf(pcm.size, at + chunk))
                onChunk(piece)
                var sum = 0.0
                for (i in 0 until piece.size / 2) { val s = ((piece[2 * i + 1].toInt() shl 8) or (piece[2 * i].toInt() and 0xff)).toShort() / 32768.0; sum += s * s }
                onLevel(kotlin.math.sqrt(sum / maxOf(1, piece.size / 2)).toFloat().coerceIn(0f, 1f) * 4f)
                at += piece.size
                // keep to real time
                val due = t0 + at.toLong() * 1_000_000_000L / (MicRecorder.SAMPLE_RATE * 2)
                val wait = (due - System.nanoTime()) / 1_000_000
                if (wait > 0) try { Thread.sleep(wait) } catch (_: InterruptedException) { break }
            }
        }, "voicebar-replay").apply { isDaemon = true; start() }
        return true
    }

    override fun stop() {
        if (usingMic) mic.stop()
        playing?.interrupt(); playing = null
    }

    companion object {
        fun dir(context: android.content.Context) = context.getExternalFilesDir("replay")
    }
}
