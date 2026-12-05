package com.ryderdavid.voicebar.voice

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** voicebar-332: with the speaker check on, the cleanup gets only the user's words. */
class DictationSpeakerCheckTest {
    private val events = mutableListOf<String>()
    private val ui = object : DictationController.Ui {
        override fun onListening() {}
        override fun onLevel(level: Float) {}
        override fun onLiveText(text: String) {}
        override fun onCleaning(raw: String) {}
        override fun onResult(text: String) { events.add("result:$text") }
        override fun onIdle() {}
        override fun onError(message: String) { events.add("error:$message") }
    }
    private class FakeAudio : AudioSource {
        var chunk: ((ByteArray) -> Unit)? = null
        override fun start(onChunk: (ByteArray) -> Unit, onLevel: (Float) -> Unit): Boolean { chunk = onChunk; return true }
        override fun stop() {}
    }
    private class FakeTranscriber : Transcriber {
        lateinit var listener: Transcriber.Listener
        var finalText: String? = null
        var commits = 0
        override fun start(listener: Transcriber.Listener) { this.listener = listener }
        override fun send(pcm: ByteArray) {}
        override fun finish(onDone: () -> Unit) { finalText?.let { listener.onCommitted(it) }; onDone() }
        override fun commit() { commits++ }
        override fun cancel() {}
    }
    private class FakeCheck(val answer: String?) : SpeakerCheck("k", ByteArray(0), okhttp3.OkHttpClient()) {
        val got = mutableListOf<List<Byte>>()
        override fun filter(pcm: ByteArray): String? { got.add(pcm.toList()); if (answer == null) problem = "no answer"; return answer }
    }
    private class Recorder : Cleaner {
        val calls = mutableListOf<Pair<String, String>>()
        override fun clean(raw: String) = clean("", raw)
        override fun clean(cleaned: String, raw: String): String? { calls.add(cleaned to raw); return "cleaned: $raw" }
    }

    private val audio = FakeAudio()
    private val transcriber = FakeTranscriber()
    private val cleaner = Recorder()
    private var check: SpeakerCheck? = null
    private val controller = DictationController(audio, { transcriber }, { cleaner }, ui,
        main = { it.run() }, background = { it.run() }, speakerCheckFactory = { check })

    @Test fun theCleanupGetsOnlyTheUsersWords() {
        val c = FakeCheck("I can make Tuesday.")
        check = c
        controller.start()
        audio.chunk!!(byteArrayOf(1, 2)); audio.chunk!!(byteArrayOf(3))
        transcriber.finalText = "I can daddy make snack Tuesday"
        controller.stop(cancel = false)
        assertEquals(listOf<Byte>(1, 2, 3), c.got.single(), "the whole recording")
        assertEquals("" to "I can make Tuesday.", cleaner.calls.single())
        assertEquals("result:cleaned: I can make Tuesday.", events.single())
    }

    @Test fun noAnswerCleansWhatWasHeard() {
        check = FakeCheck(null)
        controller.start()
        audio.chunk!!(byteArrayOf(1))
        transcriber.finalText = "I can daddy make it"
        controller.stop(cancel = false)
        assertEquals("" to "I can daddy make it", cleaner.calls.single())
    }

    @Test fun nothingIsCleanedAtAPauseWhileItsOn() {
        check = FakeCheck("x")
        controller.start()
        transcriber.listener.onPartial("hello there")
        controller.pause()
        assertEquals(0, transcriber.commits)
        assertTrue(cleaner.calls.isEmpty())
    }
}
