package com.ryderdavid.voicebar.voice

/**
 * voicebar-495c: on-device voice models never see silence. The audio is cut into [SpeechTest.WINDOW]-sample
 * windows and each is marked speech or not; a span of speech also takes up to [lead] windows before it (the
 * detector notices a word a moment after it starts, so those windows are held back until it's clear whether
 * speech follows) and [tail] windows of quiet after it (a trailing sound, a gap between words).
 *
 * Windows come out in order through [out], each marked in a span or not; [onWindow] hears every window as it's
 * judged (before the lead-in hold), for deciding things from the raw audio. Holding the lead-in delays the
 * stream by at most [lead] windows (128 ms). Single-threaded.
 */
class SpeechSpans(
    private val speech: SpeechTest,
    private val out: (FloatArray, Boolean) -> Unit,
    private val onWindow: ((FloatArray, Boolean) -> Unit)? = null,
    private val lead: Int = LEAD_WINDOWS,
    private val tail: Int = TAIL_WINDOWS,
) {
    private val pending = FloatArrayBuilder()
    private val held = ArrayDeque<FloatArray>()
    private var inSpan = false
    private var quiet = 0

    fun accept(samples: FloatArray) {
        pending.add(samples)
        while (pending.size >= SpeechTest.WINDOW) step(pending.take(SpeechTest.WINDOW))
    }

    private fun step(w: FloatArray) {
        val isSpeech = speech.isSpeech(w)
        onWindow?.invoke(w, isSpeech)
        when {
            isSpeech -> {
                if (!inSpan) { inSpan = true; while (held.isNotEmpty()) out(held.removeFirst(), true) }
                quiet = 0
                out(w, true)
            }
            inSpan && quiet < tail -> { quiet++; out(w, true) }
            else -> {
                inSpan = false
                held.addLast(w)
                if (held.size > lead) out(held.removeFirst(), false)
            }
        }
    }

    /** A commit or the end: everything held goes out now, as quiet, and a part window as it stands. */
    fun flush() {
        while (held.isNotEmpty()) out(held.removeFirst(), false)
        if (pending.size > 0) out(pending.takeAll(), inSpan)
        inSpan = false
        quiet = 0
    }

    companion object {
        /** 4 windows of 32 ms: the lead-in kept before speech the detector caught late. */
        const val LEAD_WINDOWS = 4
        /** 10 windows of 32 ms: quiet kept after speech, so word endings and short gaps aren't cut. */
        const val TAIL_WINDOWS = 10
    }
}

/**
 * voicebar-495c: decides, during one dictation, whether VoxLock is worth running: background noise louder than
 * [noiseMargin] below the user's usual level ([typical], as [MicRecorder.level]), or another voice: speech that
 * stays quieter than [near] by [farMargin] for a while, once the user has been heard talking at the phone (so a
 * dictation that's all whispers never counts as someone else). Once needed, it stays needed. Single-threaded.
 */
class VoxNeed(
    private val typical: Float,
    private val near: Float,
    private val noiseMargin: Float,
    private val farMargin: Float,
) {
    var needed = false
        private set
    /** Why it became needed, for the log. */
    var why: String? = null
        private set
    /** The loudest background level seen (the median of a second's quiet), for the log. */
    var noiseSeen = 0f
        private set

    private val quietLevels = ArrayDeque<Float>()
    private val speechLevels = ArrayDeque<Float>()
    private var nearWindows = 0
    private var farRun = 0

    fun update(level: Float, speech: Boolean) {
        if (needed) return
        if (!speech) {
            farRun = 0
            quietLevels.addLast(level)
            if (quietLevels.size > NOISE_WINDOWS) quietLevels.removeFirst()
            if (quietLevels.size == NOISE_WINDOWS) {
                val median = quietLevels.sorted()[NOISE_WINDOWS / 2]
                if (median > noiseSeen) noiseSeen = median
                if (median >= typical - noiseMargin) need("background noise at level ${"%.2f".format(median)}, speech ${"%.2f".format(typical)}")
            }
            return
        }
        speechLevels.addLast(level)
        if (speechLevels.size > SMOOTH_WINDOWS) speechLevels.removeFirst()
        val avg = speechLevels.average().toFloat()
        if (avg >= near) nearWindows++
        farRun = if (avg < near - farMargin) farRun + 1 else 0
        if (nearWindows >= NEAR_WINDOWS && farRun >= FAR_WINDOWS) need("a quieter voice at level ${"%.2f".format(avg)}, yours ${"%.2f".format(near)}+")
    }

    private fun need(reason: String) { needed = true; why = reason }

    companion object {
        /** About a second of quiet, judged by its median (a door closing isn't a noisy room). */
        const val NOISE_WINDOWS = 31
        /** Speech levels averaged over about a quarter second. */
        const val SMOOTH_WINDOWS = 8
        /** Half a second of the user talking at the phone before quieter speech counts as someone else. */
        const val NEAR_WINDOWS = 16
        /** About 0.4 s of steadily quieter speech: another voice, not a word trailing off. */
        const val FAR_WINDOWS = 12
    }
}

/** A streaming denoiser (VoxLock), float samples in and out; [reset] forgets what it heard, keeping the voice. */
interface Denoise {
    fun run(samples: FloatArray): FloatArray
    fun flush(): FloatArray
    fun reset()
}

/**
 * voicebar-495c: VoxLock over spans of speech only, and only when it's [Mode.ALWAYS] or [VoxNeed] says so, and
 * not while [hot] (checked every couple of seconds). Each span starts the denoiser afresh and ends with its flush;
 * between spans, once VoxLock is running in this dictation, quiet goes on as silence of the same length; before
 * that, the audio goes on untouched. Single-threaded.
 */
class VoxStage(
    private val denoise: Denoise,
    private val mode: VoxLock.Mode,
    private val need: VoxNeed?,
    private val emit: (FloatArray) -> Unit,
    private val hot: () -> Boolean = { false },
    private val level: (FloatArray) -> Float = MicRecorder::level,
    private val log: (String) -> Unit = {},
) {
    private var running = false
    private var engagedOnce = false
    private var hotNow = false
    private var windows = 0
    /** Samples in, and samples VoxLock ran on: for the log. */
    var heard = 0L
        private set
    var ran = 0L
        private set

    /** For [SpeechSpans.onWindow]: every window as it's judged. */
    fun judge(w: FloatArray, speech: Boolean) {
        if (windows++ % HOT_CHECK_WINDOWS == 0) {
            val h = hot()
            if (h != hotNow) log(if (h) "VoxLock paused: the phone is hot" else "VoxLock resumed: the phone cooled down")
            hotNow = h
        }
        val wasNeeded = need?.needed == true
        need?.update(level(w), speech)
        if (!wasNeeded && need?.needed == true) log("VoxLock needed: ${need.why}")
    }

    /** For [SpeechSpans.out]: each window in order, in a span of speech or not. */
    fun accept(w: FloatArray, inSpan: Boolean) {
        heard += w.size
        val engaged = !hotNow && (mode == VoxLock.Mode.ALWAYS || need?.needed == true)
        if (engaged) engagedOnce = true
        if (engaged && inSpan) {
            if (!running) { denoise.reset(); running = true }
            ran += w.size
            emit(denoise.run(w))
            return
        }
        endSpan()
        emit(if (engagedOnce && !hotNow) FloatArray(w.size) else w)
    }

    /** The span (if VoxLock is in one) is over: its last samples go out. */
    fun endSpan() {
        if (!running) return
        running = false
        val tailOut = denoise.flush()
        if (tailOut.isNotEmpty()) emit(tailOut)
    }

    /** One line for the log: how much of the dictation VoxLock actually ran on, and why. */
    fun summary(): String {
        val s = heard / 16000.0
        val r = ran / 16000.0
        val why = when {
            mode == VoxLock.Mode.ALWAYS -> "always on"
            need?.needed == true -> "needed: ${need.why}"
            else -> "not needed (background ${"%.2f".format(need?.noiseSeen ?: 0f)})"
        }
        return "VoxLock ran on ${"%.1f".format(r)} s of ${"%.1f".format(s)} s ($why)"
    }

    companion object {
        /** About every two seconds. */
        const val HOT_CHECK_WINDOWS = 64
    }
}
