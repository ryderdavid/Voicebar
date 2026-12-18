package com.ryderdavid.voicebar.voice

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** voicebar-495c.2: a cloud recognizer gets short pauses, and a new connection after the pause button. */
class CloudStreamTest {
    private val w = SpeechTest.WINDOW
    private val bySign = SpeechTest { it[0] > 0f }

    /** Windows as marks: 's' speech, '.' quiet, as 16-bit PCM. */
    private fun pcm(marks: String): List<ByteArray> = marks.map { m ->
        val v = if (m == 's') 1000 else 0
        ByteArray(w * 2) { i -> if (i % 2 == 0) (v and 0xff).toByte() else (v shr 8).toByte() }
    }

    private class Session(val name: String) : Transcriber {
        lateinit var listener: Transcriber.Listener
        val sent = ArrayList<ByteArray>()
        var commits = 0
        var cancelled = false
        /** finish() waits for the test to let it end, unless [finishAtOnce]. */
        var finishAtOnce = true
        var onFinish: (() -> Unit)? = null
        var finishing = false
        override fun start(listener: Transcriber.Listener) { this.listener = listener; listener.onReady() }
        override fun send(pcm: ByteArray) { sent += pcm }
        override fun commit() { commits++ }
        override fun finish(onDone: () -> Unit) { finishing = true; if (finishAtOnce) onDone() else onFinish = onDone }
        override fun cancel() { cancelled = true }
        val bytes get() = sent.sumOf { it.size }
    }

    private val sessions = ArrayList<Session>()
    private val events = ArrayList<String>()
    private val logs = ArrayList<String>()
    private val listener = object : Transcriber.Listener {
        override fun onPartial(text: String) { events += "partial:$text" }
        override fun onCommitted(text: String) { events += "committed:$text" }
        override fun onError(message: String) { events += "error:$message" }
        override fun onReady() { events += "ready" }
    }

    private fun stream(test: SpeechTest? = bySign, keepAlive: Int = CloudStream.KEEPALIVE_EVERY_SAMPLES, cut: Boolean = true) =
        CloudStream(open = { Session("s${sessions.size + 1}").also { sessions += it } }, speech = { test }, keepAliveSamples = keepAlive,
            cutPauses = cut, log = { logs += it }).also { it.start(listener) }

    /** voicebar-495c.18: the app sends every window; the speech test only times a commit at each pause (voicebar-495c.8). */
    @Test fun notCuttingSendsEverythingAndStillCommitsEachPause() {
        val c = stream(cut = false)
        val pause = (CloudStream.PAUSE_COMMIT_SAMPLES + w - 1) / w
        val audio = pcm("sss" + ".".repeat(pause - 1))
        audio.forEach(c::send)
        assertEquals(0, sessions[0].commits, "a short gap between words: no commit")
        pcm(".").forEach(c::send)
        assertEquals(1, sessions[0].commits, "0.6 s of quiet: the stretch is committed")
        pcm(".".repeat(300) + "ss" + ".".repeat(pause)).forEach(c::send)
        assertEquals(2, sessions[0].commits, "once per pause, and again after the next speech")
        c.finish {}
        assertEquals((3 + pause + 300 + 2 + pause) * w * 2, sessions[0].bytes, "every window went, a long pause too")
    }

    @Test fun aPauseUpToThreeSecondsGoesOnWhole() {
        val c = stream()
        val audio = pcm("ss" + ".".repeat(CloudStream.TAIL_WINDOWS) + "ss")
        audio.forEach(c::send)
        c.finish {}
        assertEquals(audio.sumOf { it.size }, sessions[0].bytes)
    }

    /** "deploy" came back as "Ploy": a soft sound the detector calls quiet, in a short pause, must still go. */
    @Test fun aQuietWordInAShortPauseStillGoes() {
        val c = stream()
        val audio = pcm("ss" + ".".repeat(20) + "ss")   // the 20 '.' stand for a word too soft to count as speech
        audio.forEach(c::send)
        c.finish {}
        assertEquals(audio.sumOf { it.size }, sessions[0].bytes)
    }

    @Test fun onlyAPauseLongerThanThreeSecondsIsCut() {
        val c = stream()
        pcm("ss" + ".".repeat(200) + "ss").forEach(c::send)
        c.finish {}
        // speech 2, the 3 s after it, the lead-in before the next speech, speech 2: the rest of the 200 windows dropped
        assertEquals((2 + CloudStream.TAIL_WINDOWS + CloudStream.LEAD_WINDOWS + 2) * w * 2, sessions[0].bytes)
        assertTrue(logs.any { it.startsWith("sent 3.5 s of 6.5 s heard") }, logs.toString())
    }

    /** voicebar-495c.8: with the quiet cut, the last word of a stretch would wait for the dictation's end. */
    @Test fun eachPauseIsCommittedOnceAndOnlyAfterSpeech() {
        val c = stream()
        // 0.6 s of quiet after speech (the quiet itself still goes on)
        val pause = (CloudStream.PAUSE_COMMIT_SAMPLES + w - 1) / w
        pcm(".".repeat(40)).forEach(c::send)
        assertEquals(0, sessions[0].commits, "quiet with no speech: nothing to commit")
        pcm("sss" + ".".repeat(pause - 1)).forEach(c::send)
        assertEquals(0, sessions[0].commits, "a short pause between words: no commit")
        pcm(".").forEach(c::send)
        assertEquals(1, sessions[0].commits, "about 0.6 s of quiet: the stretch is committed")
        pcm(".".repeat(100)).forEach(c::send)
        assertEquals(1, sessions[0].commits, "once per pause")
        pcm("ss" + ".".repeat(pause)).forEach(c::send)
        assertEquals(2, sessions[0].commits)
    }

    @Test fun aLongSilenceStillSendsATinyKeepAlive() {
        val c = stream(keepAlive = 10 * w)
        pcm(".".repeat(CloudStream.LEAD_WINDOWS + 40)).forEach(c::send)
        // the lead-in held back, 40 dropped: a keep-alive for every 10
        assertEquals(4, sessions[0].sent.size)
        assertTrue(sessions[0].sent.all { it.size == CloudStream.KEEPALIVE_SAMPLES * 2 && it.all { b -> b == 0.toByte() } })
    }

    @Test fun withoutASpeechTestEverythingGoesAsItIs() {
        val c = stream(test = null)
        val audio = pcm("s......s")
        audio.forEach(c::send)
        assertEquals(audio.sumOf { it.size }, sessions[0].bytes)
    }

    @Test fun aCommitSendsTheTailFirst() {
        val c = stream()
        pcm("ss..").forEach(c::send)
        assertEquals(4 * w * 2, sessions[0].bytes, "the two quiet windows are in the tail")
        c.commit()
        assertEquals(1, sessions[0].commits)
    }

    @Test fun pausingClosesTheConnectionAndGoingOnOpensANewOne() {
        val c = stream()
        pcm("ss").forEach(c::send)
        sessions[0].listener.onPartial("hello")
        c.hold(true)
        assertTrue(sessions[0].finishing, "the paused connection finishes: its last words still come back")
        pcm("ssss").forEach(c::send)
        assertEquals(2 * w * 2, sessions[0].bytes, "paused: nothing more is sent")
        assertEquals(1, sessions.size)
        c.hold(false)
        assertEquals(2, sessions.size, "a new connection")
        pcm("ss").forEach(c::send)
        assertEquals(2 * w * 2, sessions[1].bytes)
        assertEquals(listOf("ready", "partial:hello"), events, "ready is said once")
    }

    @Test fun wordsFromTheNewConnectionWaitForTheOldOnesLastWords() {
        val slow = CloudStream(open = { Session("x").also { it.finishAtOnce = false; sessions += it } }, speech = { bySign }, log = { logs += it })
        slow.start(listener)
        val old = sessions[0]
        slow.hold(true)
        slow.hold(false)
        val new = sessions[1]
        new.listener.onCommitted("second")
        old.listener.onCommitted("first")
        assertEquals(listOf("ready", "committed:first"), events, "the new words wait")
        var done = false
        slow.finish { done = true }
        assertTrue(!new.finishing, "the end waits for the old connection too")
        old.onFinish!!()
        assertEquals(listOf("ready", "committed:first", "committed:second"), events)
        assertTrue(new.finishing)
        new.onFinish!!()
        assertTrue(done)
    }

    @Test fun anErrorFromAPausedConnectionIsIgnored() {
        val slow = CloudStream(open = { Session("x").also { it.finishAtOnce = false; sessions += it } }, speech = { bySign }, log = { logs += it })
        slow.start(listener)
        slow.hold(true)
        sessions[0].listener.onError("closed")
        assertEquals(listOf("ready"), events)
    }

    @Test fun finishingWhilePausedEndsOnceTheLastWordsAreIn() {
        val slow = CloudStream(open = { Session("x").also { it.finishAtOnce = false; sessions += it } }, speech = { bySign }, log = { logs += it })
        slow.start(listener)
        slow.hold(true)
        var done = false
        slow.finish { done = true }
        assertTrue(!done)
        sessions[0].onFinish!!()
        assertTrue(done)
        assertEquals(1, sessions.size, "no new connection just to finish")
    }

    @Test fun nearItsTimeLimitTheConnectionIsSwappedAtAPause() {
        var now = 0L
        val c = CloudStream(open = { Session("x").also { sessions += it } }, speech = { bySign }, sessionLimitMs = 600_000,
            clock = { now }, log = { logs += it })
        c.start(listener)
        now = 600_000 - CloudStream.SOFT_MARGIN_MS
        pcm("ss").forEach(c::send)
        assertEquals(1, sessions.size, "mid-speech: not yet")
        // the tail, then the quiet past the lead-in held for the next speech: a pause
        pcm(".".repeat(CloudStream.TAIL_WINDOWS + CloudStream.LEAD_WINDOWS + 1)).forEach(c::send)
        assertEquals(2, sessions.size, "at the pause: a new connection")
        assertTrue(sessions[0].finishing)
        // and the new one starts its own clock
        pcm("ss" + ".".repeat(12)).forEach(c::send)
        assertEquals(2, sessions.size)
        // long speech with no pause: swapped anyway close to the limit
        now += 600_000 - CloudStream.HARD_MARGIN_MS
        pcm("ss").forEach(c::send)
        assertEquals(3, sessions.size)
    }

    @Test fun cancelLetsTheConnectionGo() {
        val c = stream()
        c.cancel()
        assertTrue(sessions[0].cancelled)
    }
}
