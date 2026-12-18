package com.ryderdavid.voicebar.voice

/**
 * voicebar-495c.2: what a cloud recognizer (ElevenLabs, Gemini) is sent, and when it's connected.
 *
 * - **Pauses go whole** unless [cutPauses] (off in the app since voicebar-495c.18: cutting them lost
 *   words). The speech test still times the pause commits below. With [cutPauses]:
 * - **Only long pauses are cut short.** Speech (judged by [speech], Silero in 32 ms windows) goes on
 *   with everything after it for up to [TAIL_WINDOWS] windows (3 s): a pause of 3 s or less goes on
 *   whole, so a quiet word in it, or a soft start the detector missed, still reaches the service
 *   (cut to about 0.3 s, pauses lost words: "deploy" came back as "Ploy"). Past 3 s the rest of the
 *   pause is dropped, but for a [LEAD_WINDOWS] lead-in (320 ms) before the next speech. Streamed
 *   seconds are billed, and long pauses are much of a dictation. In a long pause a little silence
 *   ([KEEPALIVE_SAMPLES]) still goes every [keepAliveSamples], so the connection isn't closed as idle.
 *   With no speech test (it couldn't load), everything goes on as before.
 * - **Each pause is committed** ([pauseCommitSamples] of quiet after the last speech, 0.6 s): a
 *   service that writes a word only once it hears what follows (ElevenLabs) would otherwise hold the
 *   last word through the pause (voicebar-495c.8). The pause's quiet still goes on after the commit.
 * - **The pause button closes the connection.** [hold] on: the session in progress finishes (its last
 *   words still come back) and nothing more is sent. [hold] off: a new session opens ([open]). Words
 *   from the new one wait until the old one's last words are in, so they keep their order.
 *
 * - **A service's time limit** ([sessionLimitMs], Gemini's 10 minutes): past [SOFT_MARGIN_MS] before it,
 *   the next pause swaps in a new connection the same way; past [HARD_MARGIN_MS] before it, the swap
 *   happens even mid-speech.
 *
 * Thread-safe: audio, [hold] and the sessions' replies may each come on their own thread.
 */
class CloudStream(
    private val open: () -> Transcriber,
    private val speech: () -> SpeechTest? = { null },
    private val keepAliveSamples: Int = KEEPALIVE_EVERY_SAMPLES,
    private val sessionLimitMs: Long? = null,
    private val pauseCommitSamples: Int? = PAUSE_COMMIT_SAMPLES,
    /** Drop the quiet of pauses over 3 s; off, every window goes and the speech test only times commits. */
    private val cutPauses: Boolean = false,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    private val log: (String) -> Unit = { com.ryderdavid.voicebar.AppLog.log("speech", it) },
) : Transcriber {
    private val lock = Any()
    private var listener: Transcriber.Listener? = null
    /** The open session; null while paused. */
    private var session: Transcriber? = null
    private var held = false
    private var ended = false
    private var toldReady = false
    /** Paused sessions still finishing, what newer sessions said meanwhile, and what waits for them all. */
    private var draining = 0
    private val waiting = ArrayList<(Transcriber.Listener) -> Unit>()
    private var onDrained: (() -> Unit)? = null

    private var spans: SpeechSpans? = null
    private var test: SpeechTest? = null
    private var triedTest = false
    /** What the spans let through, gathered for one call, sent once the lock is let go. */
    private val batch = ArrayList<ByteArray>()
    private var droppedSince = 0
    /** Samples of quiet since the last window judged speech (raw, before the lead-in and tail). */
    private var quietRun = 0
    /** For the log: samples heard and sent, and sessions opened. */
    private var heard = 0L
    private var sent = 0L
    private var sessions = 0
    private var sessionStart = 0L
    /** The last window went out as speech (or its lead-in or tail): not a pause. */
    private var inSpeech = false
    /** Speech went out since the last commit, and a pause long enough to commit it has come. */
    private var spokeSinceCommit = false
    private var commitDue = false

    override fun start(listener: Transcriber.Listener) {
        synchronized(lock) { this.listener = listener }
        openSession()
    }

    private fun openSession() {
        val t = runCatching(open).getOrElse { e ->
            synchronized(lock) { listener }?.onError(e.message ?: "Can't reach the speech service"); return
        }
        synchronized(lock) {
            if (ended) return
            session = t; sessions++; sessionStart = clock()
        }
        t.start(Relay(t))
    }

    /** Passes one session's replies on, holding them back while an older session is still finishing. */
    private inner class Relay(private val from: Transcriber) : Transcriber.Listener {
        private fun pass(event: (Transcriber.Listener) -> Unit) {
            val l = synchronized(lock) {
                if (draining > 0 && session === from) { waiting += event; return }
                listener
            } ?: return
            event(l)
        }
        override fun onReady() {
            if (synchronized(lock) { toldReady.also { toldReady = true } }) return
            pass { it.onReady() }
        }
        override fun onPartial(text: String) = pass { it.onPartial(text) }
        override fun onCommitted(text: String) = pass { it.onCommitted(text) }
        // told at once, not held back with an older session's words: it only settles what was asked just now
        override fun onCommitSkipped() { synchronized(lock) { listener }?.onCommitSkipped() }
        override fun onError(message: String) {
            // a paused session failing on its way out isn't this dictation's problem; its finish still ends
            if (synchronized(lock) { session !== from }) return
            pass { it.onError(message) }
        }
    }

    override fun send(pcm: ByteArray) {
        val (to, out) = synchronized(lock) {
            if (ended || held) return
            heard += pcm.size / 2
            val s = spansLocked()
            if (s == null) { sent += pcm.size / 2; session to listOf(pcm) }
            else { s.accept(pcmToFloats(pcm)); session to takeBatch() }
        }
        if (to != null) for (p in out) to.send(p)
        if (to != null && synchronized(lock) { commitDue.also { commitDue = false } }) {
            synchronized(lock) { listener }?.onCommitAsked()
            to.commit()
        }
        if (to != null && dueForNewSession(to)) swap(to)
    }

    private fun dueForNewSession(t: Transcriber): Boolean = synchronized(lock) {
        val limit = sessionLimitMs ?: return false
        if (session !== t || held || ended) return false
        val age = clock() - sessionStart
        age >= limit - HARD_MARGIN_MS || (age >= limit - SOFT_MARGIN_MS && !inSpeech)
    }

    /** A new connection in place of [old], which finishes in the background; its words come first. */
    private fun swap(old: Transcriber) {
        synchronized(lock) {
            if (session !== old) return
            draining++
            session = null
        }
        log("the connection is near its time limit: a new one")
        old.finish { noteFinished(old); drained() }
        openSession()
    }

    /** Every window as it's judged: a pause long enough after speech is committed (its quiet still goes on). */
    private fun judged(w: FloatArray, isSpeech: Boolean) {
        if (isSpeech) { quietRun = 0; spokeSinceCommit = true; inSpeech = true; return }
        quietRun += w.size
        if (quietRun >= SWAP_QUIET_SAMPLES) inSpeech = false
        val after = pauseCommitSamples
        if (after != null && spokeSinceCommit && quietRun >= after) { spokeSinceCommit = false; commitDue = true }
    }

    /** One window from the spans: speech (with its lead-in and up to 3 s after it) goes; past that, only the keep-alive. */
    private fun emit(w: FloatArray, inSpan: Boolean) {
        if (inSpan || !cutPauses) { droppedSince = 0; sent += w.size; batch += floatsToPcm(w); return }
        droppedSince += w.size
        if (droppedSince >= keepAliveSamples) {
            droppedSince = 0
            sent += KEEPALIVE_SAMPLES
            batch += ByteArray(KEEPALIVE_SAMPLES * 2)
        }
    }

    private fun takeBatch(): List<ByteArray> = batch.toList().also { batch.clear() }

    private fun spansLocked(): SpeechSpans? {
        if (!triedTest) {
            triedTest = true
            test = runCatching(speech).onFailure { logW("cloud speech test", it) }.getOrNull()
            spans = test?.let { SpeechSpans(it, out = ::emit, onWindow = ::judged,
                // not cutting: no lead-in held back, so nothing waits
                lead = if (cutPauses) LEAD_WINDOWS else 0, tail = TAIL_WINDOWS) }
        }
        return spans
    }

    /** What the spans are holding (the tail under way) goes out now: the talking paused or ended. */
    private fun flushSpans() {
        val (to, out) = synchronized(lock) {
            val s = spans ?: return
            s.flush()
            session to takeBatch()
        }
        if (to != null) for (p in out) to.send(p)
    }

    override fun commit() {
        flushSpans()
        synchronized(lock) { spokeSinceCommit = false; commitDue = false }
        val to = synchronized(lock) { if (held) null else session }
        if (to != null) to.commit() else synchronized(lock) { listener }?.onCommitSkipped()
    }

    /** Whether every connection this dictation used got all its words back. */
    private var allSessionsIn = true
    private var finished = false
    private fun noteFinished(t: Transcriber) { val ok = t.allIn; synchronized(lock) { if (!ok) allSessionsIn = false } }
    override val allIn: Boolean get() = synchronized(lock) { finished && allSessionsIn }

    override fun hold(on: Boolean) {
        if (on) {
            flushSpans()
            val old = synchronized(lock) {
                if (ended || held) return
                held = true
                draining++
                session.also { session = null }
            }
            log("paused: the connection closes once its last words are in")
            if (old == null) drained() else old.finish { noteFinished(old); drained() }
        } else {
            synchronized(lock) {
                if (ended || !held) return
                held = false
                droppedSince = 0
            }
            log("going on: a new connection")
            openSession()
        }
    }

    /** A paused session's last words are in: what newer ones said goes on, then whatever waited is run. */
    private fun drained() {
        val (l, events, done) = synchronized(lock) {
            draining--
            if (draining > 0) return
            Triple(listener, waiting.toList().also { waiting.clear() }, onDrained.also { onDrained = null })
        }
        if (l != null) events.forEach { it(l) }
        done?.invoke()
    }

    override fun finish(onDone: () -> Unit) {
        flushSpans()
        val end = { synchronized(lock) { finished = true }; close(); onDone() }
        val now: (() -> Unit)? = synchronized(lock) {
            if (ended) return
            val t = session
            val then: () -> Unit = if (t == null) end else ({ t.finish { noteFinished(t); end() } })
            if (draining > 0) { onDrained = then; null } else then
        }
        now?.invoke()
    }

    override fun cancel() {
        val t = synchronized(lock) { session }
        t?.cancel()
        close()
    }

    private fun close() {
        val line = synchronized(lock) {
            if (ended) return
            ended = true
            (test as? AutoCloseable)?.let { runCatching { it.close() } }
            test = null; spans = null
            if (heard == 0L) null
            else "sent ${"%.1f".format(sent / RATE)} s of ${"%.1f".format(heard / RATE)} s heard" +
                if (sessions > 1) " over $sessions connections" else ""
        }
        line?.let(log)
    }

    companion object {
        private const val RATE = 16000f
        /** Lead-in kept before speech after a long pause: 10 windows, 320 ms (Silero notices a soft start late). */
        const val LEAD_WINDOWS = 10
        /** Kept after speech: 94 windows, 3 s. A pause up to this long goes on whole; only longer ones are cut. */
        const val TAIL_WINDOWS = 94
        /** In a long pause: 100 ms of silence every 5 s. */
        const val KEEPALIVE_SAMPLES = 1600
        const val KEEPALIVE_EVERY_SAMPLES = 5 * 16000
        /** A pause is committed after this much quiet following speech: 0.6 s. */
        const val PAUSE_COMMIT_SAMPLES = 9600
        /** This much quiet and it's a pause, where a connection near its time limit may be swapped: 0.3 s. */
        const val SWAP_QUIET_SAMPLES = 4800
        /** Swap at the next pause once this close to a session's time limit... */
        const val SOFT_MARGIN_MS = 90_000L
        /** ...and regardless, this close. */
        const val HARD_MARGIN_MS = 20_000L
    }
}
