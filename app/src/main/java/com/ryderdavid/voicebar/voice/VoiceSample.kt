package com.ryderdavid.voicebar.voice

import android.content.Context
import android.util.Log
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import java.io.File

/**
 * The user's voice sample: about 20 seconds of them reading aloud, recorded on the phone and kept as a WAV
 * ([VoiceReference]). VoxLock isolates the voice in it; the speaker check (an experiment) compares against it.
 * Nothing leaves the phone.
 *
 * voicebar-495c.1: it used to come with a voiceprint for "Only my voice" (a 26 MB speaker model judging each
 * stretch of speech). That filter was removed; VoxLock does the job better. [retireVoiceprint] deletes what
 * it left behind.
 */
object VoiceSample {
    /** Sentences to read for the voice sample: varied sounds, about 30 seconds together. */
    val SENTENCES = listOf(
        "The quick brown fox jumps over the lazy dog, while a curious cat watches from the warm windowsill.",
        "On Thursday morning I'll call the pharmacy, pick up groceries, and send Jamie the photos from Saturday.",
        "Please remind me at half past six to water the garden and check whether the package arrived.",
        "Every voice is a little different: the pitch, the pace, the way we lean into vowels and soften consonants.",
    )
    /** Speech needed for a voice sample (seconds of actual talking, pauses not counted). */
    const val SECONDS = 20

    fun has(context: Context) = VoiceReference.has(context)

    fun forget(context: Context) = VoiceReference.forget(context)

    /** Once: the old voiceprint and the speaker model only "Only my voice" used. */
    fun retireVoiceprint(context: Context) {
        File(context.filesDir, "voiceprint.bin").delete()
        File(context.noBackupFilesDir, "speaker-eres2net").deleteRecursively()
    }
}

/** Is this 32 ms of audio speech? (Silero, via sherpa-onnx; stateful, so feed it in order.) */
fun interface SpeechTest {
    fun isSpeech(window: FloatArray): Boolean
    /** Size of the windows it wants. */
    companion object { const val WINDOW = 512 }
}

/** Silero VAD's per-window speech probability. */
class SileroSpeechTest(context: Context, private val threshold: Float = 0.5f) : SpeechTest, AutoCloseable {
    init { com.ryderdavid.voicebar.NativeHeapLog.event("voice.vad.load.begin") }
    private val vad = Vad(context.assets, VadModelConfig(
        sileroVadModelConfig = SileroVadModelConfig(model = "vad/silero_vad.onnx", threshold = threshold, windowSize = SpeechTest.WINDOW),
        sampleRate = 16000, numThreads = 1,
    ))
    init { com.ryderdavid.voicebar.NativeHeapLog.event("voice.vad.load.end") }
    override fun isSpeech(window: FloatArray) = vad.compute(window) >= threshold
    override fun close() {
        vad.release()
        com.ryderdavid.voicebar.NativeHeapLog.event("voice.vad.release.end")
    }
}

/** Counts the speech in a recording of the user reading aloud, so it knows when there's enough. Call from one thread. */
class SpeechCollector(private val speech: SpeechTest, private val sampleRate: Int = 16000) {
    private var speechSamples = 0
    private val pending = FloatArrayBuilder()

    /** Seconds of speech so far (pauses not counted). */
    val seconds get() = speechSamples.toFloat() / sampleRate
    val enough get() = seconds >= VoiceSample.SECONDS

    fun accept(samples: FloatArray) {
        pending.add(samples)
        while (pending.size >= SpeechTest.WINDOW) {
            val w = pending.take(SpeechTest.WINDOW)
            if (speech.isSpeech(w)) speechSamples += w.size
        }
    }
}

/** A growable float queue (append at the end, take from the front). */
internal class FloatArrayBuilder {
    private var buf = FloatArray(4096)
    private var start = 0
    private var end = 0
    val size get() = end - start

    fun add(a: FloatArray) {
        if (end + a.size > buf.size) {
            val live = size
            val nb = if (live + a.size > buf.size / 2) FloatArray(maxOf(buf.size * 2, live + a.size)) else buf
            buf.copyInto(nb, 0, start, end)
            buf = nb; start = 0; end = live
        }
        a.copyInto(buf, end); end += a.size
    }

    fun take(n: Int): FloatArray { val out = buf.copyOfRange(start, start + n); start += n; return out }
    fun takeAll(): FloatArray = take(size)
}

fun pcmToFloats(pcm: ByteArray): FloatArray {
    val f = FloatArray(pcm.size / 2)
    for (i in f.indices) f[i] = ((pcm[2 * i + 1].toInt() shl 8) or (pcm[2 * i].toInt() and 0xff)).toShort() / 32768f
    return f
}

private const val TAG = "VoicebarVoice"
internal fun logW(msg: String, t: Throwable? = null) { Log.w(TAG, msg, t); com.ryderdavid.voicebar.AppLog.log("warn", msg, t) }
