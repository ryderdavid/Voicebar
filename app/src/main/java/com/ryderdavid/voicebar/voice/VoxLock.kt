package com.ryderdavid.voicebar.voice

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiserModelConfig
import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiserVoxLockModelConfig
import com.k2fsa.sherpa.onnx.OnlineSpeechDenoiser
import com.k2fsa.sherpa.onnx.OnlineSpeechDenoiserConfig
import com.ryderdavid.voicebar.Prefs
import java.io.File

/**
 * voicebar-332, an experiment: "Isolate my voice (VoxLock)". VoxLock (Apache 2.0,
 * github.com/arbazsiddiqui/voxlock, run by sherpa-onnx) keeps one speaker's voice and takes the other
 * voices out of the audio itself, even while they talk at the same moment, which the voiceprint gate
 * can't do. It learns the voice from the voice sample saved with the voiceprint ([VoiceReference]);
 * without one, it takes the first 3 seconds of speech as the voice to keep. Runs on the phone; the
 * models (79 MB) are downloaded when the setting is turned on.
 */
object VoxLock {
    const val MODEL_NAME = "VoxLock"
    private const val ENROLL = "voxlock_enroll.onnx"
    private const val CHUNK = "voxlock_chunk_int8.onnx"
    val pack = ModelPack(MODEL_NAME, "voxlock", "https://github.com/arbazsiddiqui/voxlock/releases/download/sherpa-onnx-models/", listOf(
        ModelPack.File(ENROLL, 12_476_014, "5d06048c156bb8cd422d29848e6d38fb26a7b39f6f7fd92eccf2a6ed1ce003c6"),
        ModelPack.File(CHUNK, 66_608_910, "df61a9d0062b0adbcf1182302b1eb8b815f15ac47ea4923e8e164c1aff64121d"),
    ))

    fun enabled(context: Context) = Prefs.get(context).getBoolean(Prefs.VOXLOCK, false)
    fun active(context: Context) = enabled(context) && pack.ready(context)

    /** The denoiser (about 100 MB of memory), kept between dictations and let go after a few idle minutes. */
    object Engine {
        private const val IDLE_MS = 3 * 60_000L
        private val lock = Any()
        private var denoiser: OnlineSpeechDenoiser? = null
        /** The voice sample it was made with (path and when it was saved), so a new sample makes a new one. */
        private var madeWith: String? = null
        private val main = Handler(Looper.getMainLooper())
        private val idle = Runnable { release() }

        /** Ready for a new dictation: the same voice, everything heard before forgotten. */
        fun begin(context: Context): OnlineSpeechDenoiser = synchronized(lock) {
            main.removeCallbacks(idle)
            val sample = VoiceReference.file(context).takeIf { it.exists() }
            val key = sample?.let { "${it.path}@${it.lastModified()}" } ?: ""
            denoiser?.let { if (madeWith == key) { it.reset(); return it } }
            denoiser?.release()
            OnlineSpeechDenoiser(null, OnlineSpeechDenoiserConfig(OfflineSpeechDenoiserModelConfig(
                voxlock = OfflineSpeechDenoiserVoxLockModelConfig(
                    enrollModel = pack.file(context, ENROLL).path,
                    chunkModel = pack.file(context, CHUNK).path,
                    voiceSample = sample?.path ?: "",
                ),
                numThreads = 2, debug = false, provider = "cpu",
            ))).also { denoiser = it; madeWith = key }
        }

        fun done() { main.removeCallbacks(idle); main.postDelayed(idle, IDLE_MS) }

        fun release(): Unit = synchronized(lock) {
            main.removeCallbacks(idle)
            denoiser?.release()
            denoiser = null
            madeWith = null
        }
    }
}

/**
 * One dictation through VoxLock: 16-bit PCM in, the user's voice out (as 16-bit PCM), about a
 * tenth of a second behind. Single-threaded. Keeps count of how long the work took against how much
 * audio went through, for the log: under 1 keeps up with talking.
 */
class VoxLockPcm(context: Context) {
    private val denoiser = VoxLock.Engine.begin(context)
    private var workNanos = 0L
    private var audioSamples = 0L

    fun process(pcm: ByteArray): ByteArray {
        val t0 = System.nanoTime()
        val f = pcmToFloats(pcm)
        audioSamples += f.size
        val out = denoiser.run(f, MicRecorder.SAMPLE_RATE).samples
        workNanos += System.nanoTime() - t0
        return floatsToPcm(out)
    }

    fun flush(): ByteArray = floatsToPcm(denoiser.flush().samples)

    /** Seconds of work per second of audio. */
    val realTimeFactor get() = if (audioSamples == 0L) 0.0 else workNanos / 1e9 / (audioSamples.toDouble() / MicRecorder.SAMPLE_RATE)
    val seconds get() = audioSamples.toDouble() / MicRecorder.SAMPLE_RATE

    fun close() = VoxLock.Engine.done()
}

fun floatsToPcm(f: FloatArray): ByteArray {
    val b = ByteArray(f.size * 2)
    for (i in f.indices) {
        val s = (f[i].coerceIn(-1f, 1f) * 32767f).toInt()
        b[2 * i] = s.toByte(); b[2 * i + 1] = (s shr 8).toByte()
    }
    return b
}
