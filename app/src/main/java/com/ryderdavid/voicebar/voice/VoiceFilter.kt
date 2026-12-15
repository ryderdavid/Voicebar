package com.ryderdavid.voicebar.voice

import android.content.Context
import java.util.concurrent.Executors

/**
 * Wraps a recognizer with VoxLock: other voices taken out of the audio, on spans of speech only and, in its
 * Automatic mode, only when needed ([VoxStage]). If VoxLock can't load, audio passes through unchanged.
 */
class VoiceFilterTranscriber(private val context: Context, private val inner: Transcriber) : Transcriber {
    private val work = Executors.newSingleThreadExecutor { r -> Thread(r, "voicebar-voicefilter").apply { isDaemon = true } }
    private var vox: VoxLockDenoise? = null
    private var voxVad: SileroSpeechTest? = null
    private var voxStage: VoxStage? = null
    private var spans: SpeechSpans? = null

    override fun start(listener: Transcriber.Listener) {
        inner.start(listener)
        exec {
            if (VoxLock.active(context)) runCatching { startVox() }.onFailure { logW("voxlock", it); closeVox() }
        }
    }

    /** VoxLock loaded (or kept from the last dictation) and its speech detector, judging whether it's needed. */
    private fun startVox() {
        val t0 = android.os.SystemClock.uptimeMillis()
        val d = VoxLockDenoise(context).also { vox = it }
        val v = SileroSpeechTest(context).also { voxVad = it }
        val mode = VoxLock.mode(context)
        val typical = com.ryderdavid.voicebar.Prefs.get(context)
            .getFloat(com.ryderdavid.voicebar.Prefs.NEAR_LEVEL, AutoListenGuard.DEFAULT_TYPICAL)
        val need = if (mode == VoxLock.Mode.ALWAYS) null else VoxNeed(typical, AutoListenGuard.nearThreshold(typical),
            com.ryderdavid.voicebar.tuning.T.listenVoxlockNoiseMargin.v, com.ryderdavid.voicebar.tuning.T.listenVoxlockFarMargin.v)
        val hotPause = VoxLock.hotPause(context)
        val stage = VoxStage(d, mode, need, emit = { afterVox(floatsToPcm(it)) },
            hot = { hotPause && VoxLock.phoneHot(context) },
            log = { com.ryderdavid.voicebar.AppLog.log("filter", it) }).also { voxStage = it }
        spans = SpeechSpans(v, out = stage::accept, onWindow = stage::judge)
        com.ryderdavid.voicebar.AppLog.log("filter", "VoxLock ready in ${android.os.SystemClock.uptimeMillis() - t0} ms, " +
            "${mode.name.lowercase()}${if (hotPause) ", pauses when hot" else ""}, " +
            if (VoiceReference.has(context)) "keeping the voice in your voice sample" else "no voice sample: keeping the first voice it hears")
    }

    /** VoxLock, on speech only ([SpeechSpans]: silence never reaches a model), then the recognizer. */
    override fun send(pcm: ByteArray) = exec {
        val s = spans
        if (s == null) { afterVox(pcm); return@exec }
        runCatching { s.accept(pcmToFloats(pcm)) }.onFailure {
            // VoxLock broke mid-dictation: the rest goes through untouched
            logW("voxlock", it); closeVox(); afterVox(pcm)
        }
    }

    private fun afterVox(pcm: ByteArray) {
        if (pcm.isEmpty()) return
        inner.send(pcm)
    }

    override fun commit() = exec { drainVox(); inner.commit() }

    override fun hold(on: Boolean) = exec { if (on) drainVox(); inner.hold(on) }

    /** What VoxLock is holding (the lead-in, the span under way) goes out now. */
    private fun drainVox() {
        runCatching { spans?.flush(); voxStage?.endSpan() }.onFailure { logW("voxlock", it); closeVox() }
    }

    private fun closeVox() {
        spans = null; voxStage = null
        voxVad?.close(); voxVad = null
        vox?.close(); vox = null
    }

    override fun finish(onDone: () -> Unit) {
        exec { drainVox(); close(); inner.finish(onDone) }
        work.shutdown()
    }

    override fun cancel() {
        inner.cancel()
        exec { close() }
        work.shutdown()
    }

    private fun close() {
        voxStage?.let { st ->
            com.ryderdavid.voicebar.AppLog.log("filter", st.summary() +
                (vox?.takeIf { st.ran > 0 }?.let { " at ${"%.2f".format(it.realTimeFactor)} s of work per second" } ?: ""))
        }
        closeVox()
    }

    private fun exec(block: () -> Unit) {
        if (work.isShutdown) return
        runCatching { work.execute { runCatching(block).onFailure { logW("work", it) } } }
    }

    companion object {
        /** [t] filtered when VoxLock is on. */
        fun wrap(context: Context, t: Transcriber): Transcriber {
            val voxlock = VoxLock.active(context)
            com.ryderdavid.voicebar.AppLog.log("filter", "recognizer ${if (t is ParakeetTranscriber) "Parakeet" else "ElevenLabs"}; " +
                "VoxLock ${if (voxlock) VoxLock.mode(context).name.lowercase() else "off"}")
            return if (voxlock) VoiceFilterTranscriber(context.applicationContext, t) else t
        }
    }
}
