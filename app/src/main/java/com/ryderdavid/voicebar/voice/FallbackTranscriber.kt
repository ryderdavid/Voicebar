package com.ryderdavid.voicebar.voice

import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * The online recognizer first, with Parakeet on the phone ready to step in when the connection lets
 * it down, like the cleanup's fallback to Gemma:
 *
 * - it hasn't connected [connectWaitMs] after the tap (a slow or stalled network), or the talking
 *   ended before it ever connected;
 * - it fails partway through (the connection dropped, an error);
 * - the talking ended and it gave up before the last words came back.
 *
 * The audio it hasn't turned into text yet is kept (everything since its last committed words), so
 * Parakeet reads it from there and nothing said is lost or typed twice. Once Parakeet has taken over
 * it stays on for the rest of the dictation.
 */
class FallbackTranscriber(
    private val primary: Transcriber,
    private val backup: () -> Transcriber,
    /** Starts loading the backup's model (it takes a moment), when it looks like it'll be needed. */
    private val warmBackup: () -> Unit = {},
    private val connectWaitMs: Long = CONNECT_WAIT_MS,
    private val warmAfterMs: Long = WARM_AFTER_MS,
    private val primaryName: String = "ElevenLabs",
    private val backupName: String = "Parakeet",
    /** Told when the backup takes over, and why (for the log, and a word in the pill). */
    private val onSwitch: (String) -> Unit = {},
    private val timer: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "voicebar-stt-fallback").apply { isDaemon = true }
    },
) : Transcriber {
    private val lock = Any()
    private var listener: Transcriber.Listener? = null
    private var primaryReady = false
    private var told = false
    /** The backup, once it took over. */
    private var taken: Transcriber? = null
    private var finishing = false
    private var ended = false
    /**
     * Audio the primary hasn't committed yet, split where we asked it to commit: the first entry
     * goes when its committed words arrive, the last is what's being said now.
     */
    private val pending = ArrayDeque<ArrayList<ByteArray>>().apply { addLast(ArrayList()) }
    private var pendingBytes = 0L
    private val timers = ArrayList<ScheduledFuture<*>>()

    override val allIn: Boolean get() = synchronized(lock) { taken }?.allIn ?: primary.allIn

    /** For tests and the log: whether the backup took over. */
    val switched: Boolean get() = synchronized(lock) { taken != null }

    override fun start(listener: Transcriber.Listener) {
        synchronized(lock) { this.listener = listener }
        schedule(warmAfterMs) { if (!primaryReady && taken == null) warmBackup() }
        schedule(connectWaitMs) { if (!primaryReady && taken == null && !ended) takeOver("no connection after ${connectWaitMs / 100 / 10.0} s") }
        primary.start(object : Transcriber.Listener {
            override fun onReady() {
                val tell = synchronized(lock) {
                    if (taken != null || ended) return
                    primaryReady = true
                    !told.also { told = true }
                }
                if (tell) listener.onReady()
            }

            override fun onPartial(text: String) {
                synchronized(lock) { if (taken != null || ended) return }
                listener.onPartial(text)
            }

            override fun onCommitted(text: String) {
                synchronized(lock) {
                    if (taken != null || ended) return
                    if (pending.size > 1) pendingBytes -= pending.removeFirst().sumOf { it.size.toLong() }
                    else { pendingBytes = 0; pending.first().clear() }
                }
                listener.onCommitted(text)
            }

            // the primary commits a pause on its own: what's said next is a new piece, read on its own if it comes to that
            override fun onCommitAsked() {
                synchronized(lock) { if (taken == null && !ended) pending.addLast(ArrayList()) }
            }

            // that commit didn't go out: its piece and the one after are still one, answered by one commit
            override fun onCommitSkipped() {
                synchronized(lock) {
                    if (taken != null || ended || pending.size < 2) return
                    val last = pending.removeLast()
                    pending.last().addAll(last)
                }
            }

            override fun onError(message: String) {
                synchronized(lock) { if (taken != null || ended) return }
                // nothing heard isn't the connection's fault: Parakeet wouldn't hear more
                if (message == "Didn't hear anything") listener.onError(message)
                else takeOver(message)
            }
        })
    }

    override fun send(pcm: ByteArray) {
        val to = synchronized(lock) {
            if (ended) return
            taken ?: run {
                pending.last().add(pcm)
                pendingBytes += pcm.size
                // keep at most the last couple of minutes: older audio is dropped from the oldest end
                while (pendingBytes > MAX_PENDING_BYTES) {
                    val first = pending.first()
                    if (first.isEmpty()) { if (pending.size > 1) pending.removeFirst() else break } else pendingBytes -= first.removeAt(0).size
                }
                primary
            }
        }
        to.send(pcm)
    }

    override fun commit() {
        val to = synchronized(lock) {
            if (ended || finishing) return
            taken ?: run { pending.addLast(ArrayList()); primary }
        }
        to.commit()
    }

    override fun hold(on: Boolean) {
        val to = synchronized(lock) { if (ended) return; taken ?: primary }
        to.hold(on)
    }

    override fun finish(onDone: () -> Unit) {
        val plan = synchronized(lock) {
            if (ended) return
            finishing = true
            when {
                taken != null -> 0
                !primaryReady -> 1
                else -> 2
            }
        }
        when (plan) {
            0 -> taken!!.finish { end(); onDone() }
            // the talking ended before the primary connected: Parakeet reads it all now, rather than
            // waiting on a connection that may never come
            1 -> { takeOver("finished before connecting"); synchronized(lock) { taken }?.finish { end(); onDone() } ?: run { end(); onDone() } }
            else -> {
                // slow to answer: start loading Parakeet in case the last words don't come back
                schedule(WARM_AT_END_MS) { if (hasPending()) warmBackup() }
                primary.finish {
                    // it gave up (or failed) before the last words came back: Parakeet reads them. When it
                    // says every word came back, what's left is the quiet after them: nothing to re-read
                    if (!primary.allIn && hasPending()) {
                        takeOver("the last words didn't come back")
                        val b = synchronized(lock) { taken }
                        if (b != null) { b.finish { end(); onDone() }; return@finish }
                    }
                    end(); onDone()
                }
            }
        }
    }

    override fun cancel() {
        val b = synchronized(lock) { ended = true; taken }
        stopTimers()
        primary.cancel()
        b?.cancel()
    }

    private fun hasPending() = synchronized(lock) { pendingBytes > 0 }

    /** The backup takes over: the primary is let go, and what it hadn't committed is read again. */
    private fun takeOver(why: String) {
        val l: Transcriber.Listener
        val b: Transcriber
        val replay: List<List<ByteArray>>
        synchronized(lock) {
            if (taken != null || ended) return
            l = listener ?: return
            b = runCatching(backup).getOrElse {
                l.onError(why); return
            }
            taken = b
            replay = pending.map { it.toList() }
            pending.clear(); pendingBytes = 0
        }
        val seconds = replay.sumOf { s -> s.sumOf { it.size } } / (MicRecorder.SAMPLE_RATE * 2f)
        com.ryderdavid.voicebar.AppLog.log("speech", "$primaryName: $why. $backupName takes over (re-reading ${"%.1f".format(seconds)} s)")
        onSwitch(why)
        primary.cancel()
        b.start(object : Transcriber.Listener {
            override fun onReady() {
                val tell = synchronized(lock) { !told.also { told = true } }
                if (tell) l.onReady()
            }
            override fun onPartial(text: String) = l.onPartial(text)
            override fun onCommitted(text: String) = l.onCommitted(text)
            override fun onError(message: String) = l.onError(message)
        })
        // what the primary hadn't committed, in the same pieces: a commit where we'd asked for one
        replay.forEachIndexed { i, seg ->
            seg.forEach(b::send)
            if (i < replay.size - 1) b.commit()
        }
    }

    private fun end() {
        synchronized(lock) { ended = true }
        stopTimers()
    }

    private fun schedule(ms: Long, job: () -> Unit) {
        val f = runCatching {
            timer.schedule({ runCatching(job) }, ms, TimeUnit.MILLISECONDS)
        }.getOrNull() ?: return
        synchronized(lock) { timers += f }
    }

    private fun stopTimers() {
        synchronized(lock) { timers.forEach { it.cancel(false) }; timers.clear() }
        timer.shutdown()
    }

    companion object {
        /** A healthy connection opens in well under a second; past this, Parakeet takes over. */
        const val CONNECT_WAIT_MS = 3_000L
        /** Parakeet starts loading if the connection is this slow. */
        const val WARM_AFTER_MS = 1_000L
        /** At the end, Parakeet starts loading if the last words haven't come back by now. */
        const val WARM_AT_END_MS = 1_000L
        /** Two minutes of audio (16 kHz, 16-bit). */
        const val MAX_PENDING_BYTES = 2L * 60 * MicRecorder.SAMPLE_RATE * 2
    }
}
