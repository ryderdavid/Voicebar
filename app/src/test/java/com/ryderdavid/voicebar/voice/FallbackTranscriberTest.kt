package com.ryderdavid.voicebar.voice

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FallbackTranscriberTest {
    /** A recognizer that does what it's told, and remembers what it was given. */
    private class Fake : Transcriber {
        var listener: Transcriber.Listener? = null
        val sent = ArrayList<String>()
        var commits = 0
        var cancelled = false
        var finishedWith: (() -> Unit)? = null
        var allInAtEnd = false
        override val allIn: Boolean get() = allInAtEnd
        override fun start(listener: Transcriber.Listener) { this.listener = listener }
        override fun send(pcm: ByteArray) { sent += String(pcm) }
        override fun commit() { commits++; sent += "|" }
        override fun finish(onDone: () -> Unit) { finishedWith = onDone }
        override fun cancel() { cancelled = true }
    }

    private class Heard : Transcriber.Listener {
        val events = ArrayList<String>()
        var ready = 0
        override fun onPartial(text: String) { events += "~$text" }
        override fun onCommitted(text: String) { events += text }
        override fun onError(message: String) { events += "!$message" }
        override fun onReady() { ready++ }
    }

    private fun pcm(s: String) = s.toByteArray()

    private fun setup(connectWaitMs: Long = 60_000): Triple<FallbackTranscriber, Fake, Fake> {
        val eleven = Fake(); val parakeet = Fake()
        val f = FallbackTranscriber(eleven, { parakeet }, connectWaitMs = connectWaitMs, warmAfterMs = 60_000)
        return Triple(f, eleven, parakeet)
    }

    @Test fun aHealthyConnectionNeverWakesParakeet() {
        val (f, eleven, parakeet) = setup()
        val heard = Heard()
        f.start(heard)
        eleven.listener!!.onReady()
        f.send(pcm("a")); f.send(pcm("b"))
        eleven.listener!!.onPartial("hello")
        f.commit()
        eleven.listener!!.onCommitted("Hello.")
        assertEquals(listOf("a", "b", "|"), eleven.sent)
        assertEquals(listOf("~hello", "Hello."), heard.events)
        assertEquals(1, heard.ready)
        var done = false
        f.finish { done = true }
        eleven.listener!!.onCommitted("")
        eleven.finishedWith!!()
        assertTrue(done)
        assertFalse(f.switched)
        assertTrue(parakeet.sent.isEmpty())
    }

    @Test fun noConnectionInTimeAndParakeetHearsEverythingSaidSoFar() {
        val (f, eleven, parakeet) = setup(connectWaitMs = 50)
        val heard = Heard()
        f.start(heard)
        f.send(pcm("a")); f.send(pcm("b"))
        Thread.sleep(300)
        assertTrue(f.switched)
        assertTrue(eleven.cancelled)
        assertEquals(listOf("a", "b"), parakeet.sent)
        f.send(pcm("c"))
        assertEquals(listOf("a", "b", "c"), parakeet.sent)
        assertEquals(listOf("a", "b"), eleven.sent)
        parakeet.listener!!.onReady()
        parakeet.listener!!.onCommitted("ABC.")
        assertEquals(1, heard.ready)
        assertEquals(listOf("ABC."), heard.events)
    }

    @Test fun aDropPartwayRereadsOnlyWhatWasntCommitted() {
        val (f, eleven, parakeet) = setup()
        val heard = Heard()
        f.start(heard)
        eleven.listener!!.onReady()
        f.send(pcm("one")); f.commit()
        f.send(pcm("two")); f.commit()          // asked to commit, its words not back yet
        eleven.listener!!.onCommitted("One.")   // the first piece came back
        f.send(pcm("three"))
        eleven.listener!!.onError("Can't reach the speech service")
        assertTrue(f.switched)
        // "two" (still owed) then a commit where we'd asked for one, then what's being said now
        assertEquals(listOf("two", "|", "three"), parakeet.sent)
        assertEquals(listOf("One."), heard.events) // the error itself isn't passed on
        // late replies from the old connection are ignored
        eleven.listener!!.onCommitted("Two.")
        assertEquals(listOf("One."), heard.events)
    }

    /** voicebar-495c.8: the cloud stream commits pauses on its own; what's said after one isn't forgotten. */
    @Test fun aPauseTheRecognizerCommitsOnItsOwnSplitsTheKeptAudio() {
        val (f, eleven, parakeet) = setup()
        f.start(Heard())
        eleven.listener!!.onReady()
        f.send(pcm("one"))
        eleven.listener!!.onCommitAsked()       // the stream committed the pause by itself
        f.send(pcm("two"))                      // said before the first piece's words came back
        eleven.listener!!.onCommitted("One.")
        eleven.listener!!.onError("Can't reach the speech service")
        assertEquals(listOf("two"), parakeet.sent, "only what wasn't committed is read again")
    }

    /**
     * voicebar-495c.13: two asks at one pause (the stream's own and the controller's) send one commit.
     * The skipped one mustn't leave the kept audio a piece out of step, or a later drop re-reads words
     * already typed.
     */
    @Test fun aSkippedCommitKeepsTheKeptAudioInStep() {
        val (f, eleven, parakeet) = setup()
        f.start(Heard())
        eleven.listener!!.onReady()
        f.send(pcm("one"))
        eleven.listener!!.onCommitAsked()       // the stream commits the pause
        f.commit()                              // and the controller asks too: nothing new, skipped
        eleven.listener!!.onCommitSkipped()
        f.send(pcm("two"))
        eleven.listener!!.onCommitted("One.")
        eleven.listener!!.onCommitAsked()
        f.send(pcm("three"))
        eleven.listener!!.onCommitted("Two.")
        eleven.listener!!.onError("Can't reach the speech service")
        assertEquals(listOf("three"), parakeet.sent, "\"two\" was typed already: not read again")
    }

    /** voicebar-495c.13: every word came back; the quiet after them isn't "words that didn't come back". */
    @Test fun allWordsBackAndTheQuietAfterIsntReread() {
        val (f, eleven, parakeet) = setup()
        f.start(Heard())
        eleven.listener!!.onReady()
        f.send(pcm("one")); f.commit()
        eleven.listener!!.onCommitted("One.")
        f.send(pcm("quiet"))
        eleven.allInAtEnd = true
        var done = false
        f.finish { done = true }
        eleven.finishedWith!!()
        assertTrue(done)
        assertFalse(f.switched, "Parakeet isn't loaded to read silence")
        assertTrue(parakeet.sent.isEmpty())
    }

    @Test fun cutShortAtTheEndAndParakeetReadsWhatsLeft() {
        val (f, eleven, parakeet) = setup()
        f.start(Heard())
        eleven.listener!!.onReady()
        f.send(pcm("one"))
        var done = false
        f.finish { done = true }
        eleven.finishedWith!!()                 // timed out: allIn stays false
        assertTrue(f.switched)
        assertEquals(listOf("one"), parakeet.sent)
        parakeet.finishedWith!!()
        assertTrue(done)
    }

    /** voicebar-495c.9: a backup can itself have a backup (Gemini, then Scribe, then Parakeet). */
    @Test fun backupsChain() {
        val gemini = Fake(); val scribe = Fake(); val parakeet = Fake()
        val inner = FallbackTranscriber(scribe, { parakeet }, connectWaitMs = 60_000, warmAfterMs = 60_000, primaryName = "ElevenLabs")
        val f = FallbackTranscriber(gemini, { inner }, connectWaitMs = 60_000, warmAfterMs = 60_000, primaryName = "Gemini", backupName = "ElevenLabs")
        val heard = Heard()
        f.start(heard)
        gemini.listener!!.onReady()
        f.send(pcm("a"))
        gemini.listener!!.onError("This model is currently experiencing high demand")
        assertEquals(listOf("a"), scribe.sent, "Scribe reads what Gemini was refused")
        scribe.listener!!.onReady()
        f.send(pcm("b"))
        scribe.listener!!.onError("Can't reach the speech service")
        assertEquals(listOf("a", "b"), parakeet.sent, "and Parakeet, when Scribe fails too")
        parakeet.listener!!.onCommitted("AB.")
        assertEquals(listOf("AB."), heard.events)
    }

    @Test fun hearingNothingIsNotTheConnectionsFault() {
        val (f, eleven, _) = setup()
        val heard = Heard()
        f.start(heard)
        eleven.listener!!.onReady()
        eleven.listener!!.onError("Didn't hear anything")
        assertFalse(f.switched)
        assertEquals(listOf("!Didn't hear anything"), heard.events)
    }

    @Test fun finishingBeforeItConnectsHandsItAllToParakeetAtOnce() {
        val (f, eleven, parakeet) = setup()
        f.start(Heard())
        f.send(pcm("quick"))
        var done = false
        f.finish { done = true }
        assertTrue(f.switched)
        assertTrue(eleven.cancelled)
        assertEquals(listOf("quick"), parakeet.sent)
        parakeet.finishedWith!!()
        assertTrue(done)
    }

    @Test fun lastWordsThatNeverCameBackAreReadByParakeet() {
        val (f, eleven, parakeet) = setup()
        val heard = Heard()
        f.start(heard)
        eleven.listener!!.onReady()
        f.send(pcm("first")); f.commit()
        eleven.listener!!.onCommitted("First.")
        f.send(pcm("last"))
        val done = CountDownLatch(1)
        f.finish { done.countDown() }
        eleven.finishedWith!!()                // it gave up without the last words
        assertTrue(f.switched)
        assertEquals(listOf("last"), parakeet.sent)
        parakeet.listener!!.onCommitted("Last.")
        parakeet.finishedWith!!()
        assertTrue(done.await(1, TimeUnit.SECONDS))
        assertEquals(listOf("First.", "Last."), heard.events)
    }

    @Test fun keptAudioIsCappedFromTheOldestEnd() {
        val (f, eleven, parakeet) = setup()
        f.start(Heard())
        eleven.listener!!.onReady()
        val chunk = ByteArray(32_000) // a second
        repeat(130) { f.send(chunk) }
        eleven.listener!!.onError("Can't reach the speech service")
        assertEquals(120, parakeet.sent.size)
    }
}
