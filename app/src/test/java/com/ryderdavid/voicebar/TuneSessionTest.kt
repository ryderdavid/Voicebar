package com.ryderdavid.voicebar

import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.ryderdavid.voicebar.tuning.TuningStore
import com.ryderdavid.voicebar.voice.AudioSource
import com.ryderdavid.voicebar.voice.Secrets
import com.ryderdavid.voicebar.voice.Transcriber
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** The feedback sheet's session, spoken to: heard, sent, proposed, accepted, undone. */
@RunWith(RobolectricTestRunner::class)
class TuneSessionTest {
    private class FakeMic : AudioSource {
        var chunk: ((ByteArray) -> Unit)? = null; var level: ((Float) -> Unit)? = null; var stopped = false
        override fun start(onChunk: (ByteArray) -> Unit, onLevel: (Float) -> Unit): Boolean { chunk = onChunk; level = onLevel; return true }
        override fun stop() { stopped = true }
    }
    private class FakeEars : Transcriber {
        var listener: Transcriber.Listener? = null; var bytes = 0; var cancelled = false
        override fun start(listener: Transcriber.Listener) { this.listener = listener }
        override fun send(pcm: ByteArray) { bytes += pcm.size }
        override fun finish(onDone: () -> Unit) { listener?.onCommitted("it keeps changing words I typed right."); onDone() }
        override fun cancel() { cancelled = true }
    }

    @org.junit.Before fun keys() { Secrets.allowPlaintextForTests = true }
    @org.junit.After fun noKeys() { Secrets.allowPlaintextForTests = false }

    private fun idle(until: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!until() && System.currentTimeMillis() < end) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(20) }
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test fun `a spoken complaint is heard, answered with a proposal, accepted and undone`() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        assertTrue(Secrets.put(context, Secrets.ANTHROPIC, "test-key"))
        assertTrue(Secrets.put(context, Secrets.ELEVENLABS, "test-key"))
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody(JSONObject().put("stop_reason", "end_turn")
            .put("usage", JSONObject().put("input_tokens", 100).put("output_tokens", 20))
            .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", JSONObject()
                .put("reply", "I'll make autocorrect leave more of your words alone.")
                .put("name", "Gentler autocorrect").put("summary", "Changes fewer words.")
                .put("changes", JSONArray().put(JSONObject().put("id", "autocorrect.original_margin").put("value", "3").put("note", "Trusts what you typed more."))).toString())))
            .toString()))
        server.start()
        val mic = FakeMic(); val ears = FakeEars()
        val session = TuneSession(context, mapOf(com.ryderdavid.voicebar.tuning.TuneAssistant.Brain.OPUS to server.url("/v1/messages").toString()), recognizer = { _, _ -> ears }, microphone = { mic })
        try {
            assertTrue(session.canListen)
            session.startListening()
            assertTrue(session.listening)
            mic.chunk!!(ByteArray(3200)); mic.level!!(0.4f)
            ears.listener!!.onPartial("Autocorrect is too pushy,")
            idle { session.heard.isNotEmpty() }
            assertEquals("Autocorrect is too pushy,", session.heard, "what's heard shows while talking")
            assertEquals(3200, ears.bytes)
            ears.listener!!.onCommitted("Autocorrect is too pushy,")
            idle { false || session.heard.endsWith(",") }

            session.finishListening()
            assertTrue(mic.stopped)
            idle { session.messages.any { it is TuneSession.Msg.Assistant } }
            val asked = assertIs<TuneSession.Msg.User>(session.messages.first())
            assertEquals("Autocorrect is too pushy, it keeps changing words I typed right.", asked.text)
            val answer = assertIs<TuneSession.Msg.Assistant>(session.messages.last())
            assertEquals("Gentler autocorrect", answer.proposal?.name)
            assertTrue(server.takeRequest().body.readUtf8().contains("Autocorrect is too pushy"))

            assertEquals(TuningStore.BUILT_IN, session.store.activeId())
            session.accept(answer)
            assertEquals(TuneSession.State.ACCEPTED, answer.state)
            assertNotEquals(TuningStore.BUILT_IN, session.store.activeId())
            assertEquals(asked.text, session.store.get(session.store.activeId())!!.request, "the version remembers what was asked")
            session.undo(answer)
            assertEquals(TuneSession.State.UNDONE, answer.state)
            assertEquals(TuningStore.BUILT_IN, session.store.activeId())
            assertEquals(1, session.store.list().size, "the undone version is kept")
        } finally { session.close(); server.shutdown(); session.store.activate(TuningStore.BUILT_IN) }
    }

    @Test fun `stopping without sending says nothing to the assistant`() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        assertTrue(Secrets.put(context, Secrets.ELEVENLABS, "test-key"))
        val mic = FakeMic(); val ears = FakeEars()
        val session = TuneSession(context, recognizer = { _, _ -> ears }, microphone = { mic })
        try {
            session.startListening()
            session.finishListening(send = false)
            assertTrue(ears.cancelled); assertTrue(mic.stopped)
            assertTrue(session.messages.isEmpty())
        } finally { session.close() }
    }
}
