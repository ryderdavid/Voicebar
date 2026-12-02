package com.ryderdavid.voicebar.voice

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The opt-in finalizer at Finish: used only when it checks out, otherwise the usual path, nothing lost (voicebar-6z8). */
class DictationFinalizerTest {
    private val events = mutableListOf<String>()
    private val ui = object : DictationController.Ui {
        override fun onListening() { events.add("listening") }
        override fun onLevel(level: Float) {}
        override fun onLiveText(text: String) { events.add("live:$text") }
        override fun onCleaning(raw: String) { events.add("cleaning:$raw") }
        override fun onResult(text: String) { events.add("result:$text") }
        override fun onIdle() { events.add("idle") }
        override fun onError(message: String) { events.add("error:$message") }
        override fun onNotCleaned(why: String) { events.add("notCleaned:$why") }
        override fun onFinishedBy(service: String) { events.add("finishedBy:$service") }
    }

    private class FakeAudio : AudioSource {
        var chunk: ((ByteArray) -> Unit)? = null
        override fun start(onChunk: (ByteArray) -> Unit, onLevel: (Float) -> Unit): Boolean { chunk = onChunk; return true }
        override fun stop() {}
    }

    private class FakeTranscriber : Transcriber {
        lateinit var listener: Transcriber.Listener
        var finalText: String? = null
        var commitText: String? = null
        override fun start(listener: Transcriber.Listener) { this.listener = listener }
        override fun send(pcm: ByteArray) {}
        override fun finish(onDone: () -> Unit) { finalText?.let { listener.onCommitted(it) }; onDone() }
        override fun commit() { commitText?.let { listener.onCommitted(it) } }
        override fun cancel() {}
    }

    /** Answers from a script and records what it got. */
    private class FakeFinalizer(val answer: (ByteArray, String) -> String?) : AudioFinalizer {
        override val service = "AssemblyAI"
        override var problem: String? = null
        val calls = mutableListOf<Pair<List<Byte>, String>>()
        override fun finish(pcm: ByteArray, heard: String): String? { calls.add(pcm.toList() to heard); return answer(pcm, heard) }
    }

    private class Recorder(val answer: (String, String) -> String?) : Cleaner {
        val calls = mutableListOf<Pair<String, String>>()
        override fun clean(raw: String) = clean("", raw)
        override fun clean(cleaned: String, raw: String): String? { calls.add(cleaned to raw); return answer(cleaned, raw) }
    }

    private val audio = FakeAudio()
    private val transcriber = FakeTranscriber()
    private var cleaner: Cleaner? = null
    private var finalizer: AudioFinalizer? = null
    private var factoryCalls = 0
    private val queued = ArrayList<Runnable>()
    private var inline = true

    private val controller = DictationController(
        audio, { transcriber }, { cleaner }, ui,
        main = { it.run() }, background = { if (inline) it.run() else queued.add(it) },
        finalizerFactory = { factoryCalls++; finalizer },
    )

    private fun say(vararg chunks: ByteArray, final: String) {
        controller.start()
        chunks.forEach { audio.chunk!!(it) }
        transcriber.finalText = final
    }

    private fun result() = events.single { it.startsWith("result:") }

    @Test fun anAcceptedFinishIsTypedAndTheCleanupModelIsNotAsked() {
        val f = FakeFinalizer { _, _ -> "Send me the Q3 numbers before the meeting tomorrow." }
        finalizer = f
        val rec = Recorder { _, _ -> "the model's text" }
        cleaner = rec
        say(byteArrayOf(1, 2), byteArrayOf(3), final = "send me the q3 numbers before the meeting tomorrow")
        controller.stop(cancel = false)
        assertEquals(listOf<Byte>(1, 2, 3) to "send me the q3 numbers before the meeting tomorrow", f.calls.single(), "the whole recording and what was heard live")
        assertTrue(rec.calls.isEmpty())
        assertEquals(listOf("cleaning:send me the q3 numbers before the meeting tomorrow", "finishedBy:AssemblyAI",
            "result:Send me the Q3 numbers before the meeting tomorrow.", "idle"), events.takeLast(4))
    }

    @Test fun aRejectedFinishGoesTheUsualWay() {
        finalizer = FakeFinalizer { _, _ -> null }.apply { problem = "AssemblyAI's reply left out 9 of your 10 words" }
        val rec = Recorder { _, raw -> raw.replaceFirstChar { it.uppercase() } + "." }
        cleaner = rec
        say(byteArrayOf(1), final = "meet on tuesday at three")
        controller.stop(cancel = false)
        assertEquals(listOf("" to "meet on tuesday at three"), rec.calls)
        assertEquals("result:Meet on tuesday at three.", result())
        assertFalse(events.any { it.startsWith("notCleaned") || it.startsWith("finishedBy") }, "the usual cleanup worked")
    }

    @Test fun aRejectedFinishWithNoCleanupModelTypesWhatWasHeardAndHoldsTheSend() {
        finalizer = FakeFinalizer { _, _ -> null }.apply { problem = "AssemblyAI's cleanup failed (timeout)" }
        say(byteArrayOf(1), final = "meet on tuesday at three")
        controller.stop(cancel = false)
        assertEquals(listOf("notCleaned:AssemblyAI's cleanup failed (timeout)", "result:meet on tuesday at three", "idle"), events.takeLast(3),
            "not cleaned first, so a swipe to send doesn't go")
    }

    @Test fun aFinishThatThrowsGoesTheUsualWay() {
        finalizer = FakeFinalizer { _, _ -> throw java.io.InterruptedIOException("timeout") }
        cleaner = Recorder { _, _ -> "Meet on Tuesday at three." }
        say(byteArrayOf(1), final = "meet on tuesday at three")
        controller.stop(cancel = false)
        assertEquals("result:Meet on Tuesday at three.", result())
    }

    @Test fun aFailedUsualCleanupAfterARejectedFinishSaysTheUsualWhy() {
        finalizer = FakeFinalizer { _, _ -> null }.apply { problem = "AssemblyAI answered 503" }
        cleaner = Recorder { _, _ -> null }
        say(byteArrayOf(1), final = "meet on tuesday at three")
        controller.stop(cancel = false)
        assertEquals("result:meet on tuesday at three", result(), "as heard: nothing lost")
        assertEquals("notCleaned:no reply from Claude", events.single { it.startsWith("notCleaned") })
    }

    @Test fun withoutTheOptInNothingChanges() {
        val rec = Recorder { _, _ -> "Meet on Tuesday." }
        cleaner = rec
        say(byteArrayOf(1), final = "meet on tuesday")
        controller.stop(cancel = false)
        assertEquals(1, factoryCalls, "asked once, at the start")
        assertEquals(listOf("" to "meet on tuesday"), rec.calls)
        assertEquals("result:Meet on Tuesday.", result())
    }

    @Test fun aDictationWithWordsAlreadyTypedIsNotSent() {
        val f = FakeFinalizer { _, _ -> "Everything." }
        finalizer = f
        cleaner = Recorder { _, raw -> raw }
        controller.start()
        audio.chunk!!(byteArrayOf(1))
        transcriber.listener.onCommitted("first part typed")
        controller.markBoundary(3)
        transcriber.finalText = "second part"
        controller.stop(cancel = false)
        assertTrue(f.calls.isEmpty(), "the recording holds words already in the field")
        assertEquals("result:second part", result())
    }

    @Test fun aCutCommandOrSpokenFormattingKeepsTheUsualWay() {
        val f = FakeFinalizer { _, _ -> "Everything." }
        finalizer = f
        controller.start()
        audio.chunk!!(byteArrayOf(1))
        transcriber.listener.onCommitted("hello there voice bar send")
        controller.cutLast(3)
        controller.stop(cancel = false)
        assertEquals("result:hello there", result())
        events.clear()
        controller.start()
        audio.chunk!!(byteArrayOf(1))
        transcriber.finalText = "watched title case the lord of the rings end title case"
        controller.stop(cancel = false)
        assertEquals("result:watched The Lord of the Rings", result())
        assertTrue(f.calls.isEmpty())
    }

    @Test fun cancelledOrAbortedNothingIsFinishedLater() {
        val f = FakeFinalizer { _, _ -> "Late text." }
        finalizer = f
        inline = false
        say(byteArrayOf(1), final = "meet on tuesday")
        controller.stop(cancel = false)
        assertEquals(DictationController.State.CLEANING, controller.state)
        controller.abort()
        queued.removeAt(0).run()
        assertEquals(1, f.calls.size)
        assertFalse(events.any { it.startsWith("result:") || it.startsWith("finishedBy") }, "a stale finish types nothing")
        // cancelled while listening: never asked
        events.clear()
        say(byteArrayOf(1), final = "never sent")
        controller.stop(cancel = true)
        assertEquals(1, f.calls.size)
        assertTrue(queued.isEmpty())
    }

    @Test fun thePauseCleanedTextIsReplacedOnlyByAWholeFinish() {
        val f = FakeFinalizer { _, heard -> if (heard == "meet on tuesday no wait wednesday") "Meet on Wednesday." else null }
        finalizer = f
        val rec = Recorder { cleaned, _ -> if (cleaned.isEmpty()) "Meet on Tuesday." else "unused" }
        cleaner = rec
        controller.start()
        audio.chunk!!(byteArrayOf(1))
        transcriber.listener.onPartial("meet on tuesday")
        transcriber.commitText = "meet on tuesday"
        controller.pause()
        transcriber.finalText = "no wait wednesday"
        controller.stop(cancel = false)
        assertEquals("meet on tuesday no wait wednesday", f.calls.single().second, "checked against everything heard, not the pause's cleanup")
        assertEquals(1, rec.calls.size, "only the pause's cleanup")
        assertEquals("result:Meet on Wednesday.", result())
    }

    @Test fun nothingNewSinceThePauseNeedsNoFinish() {
        val f = FakeFinalizer { _, _ -> "Other." }
        finalizer = f
        cleaner = Recorder { _, _ -> "Meet on Tuesday." }
        controller.start()
        audio.chunk!!(byteArrayOf(1))
        transcriber.listener.onPartial("meet on tuesday")
        transcriber.commitText = "meet on tuesday"
        controller.pause()
        controller.stop(cancel = false)
        assertTrue(f.calls.isEmpty())
        assertEquals("result:Meet on Tuesday.", result())
    }

    @Test fun pausedAudioGoesInTheRecordingAsSilence() {
        val f = FakeFinalizer { _, _ -> null }
        finalizer = f
        controller.start()
        audio.chunk!!(byteArrayOf(5))
        controller.hold(true)
        audio.chunk!!(byteArrayOf(6))
        controller.hold(false)
        transcriber.finalText = "hi"
        controller.stop(cancel = false)
        assertEquals(listOf<Byte>(5, 0), f.calls.single().first)
    }
}
