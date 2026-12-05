package com.ryderdavid.voicebar

import android.app.Application
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import com.ryderdavid.voicebar.voice.AudioSource
import com.ryderdavid.voicebar.voice.CorpusAudioSource
import com.ryderdavid.voicebar.voice.VoiceCorpus
import com.ryderdavid.voicebar.voice.VoiceReference
import org.json.JSONObject
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** voicebar-332: "Save my dictation audio" keeps each dictation as a WAV with a note beside it. */
@RunWith(RobolectricTestRunner::class)
class VoiceCorpusTest {
    private val ctx = ApplicationProvider.getApplicationContext<Application>()

    /** A microphone that hands over [chunks] of 100 ms as soon as it starts. */
    private class FakeMic(private val chunks: Int, private val value: Byte = 7) : AudioSource {
        override fun start(onChunk: (ByteArray) -> Unit, onLevel: (Float) -> Unit): Boolean {
            repeat(chunks) { onChunk(ByteArray(3200) { value }) }
            return true
        }
        override fun stop() {}
    }

    @AfterTest fun clean() { VoiceCorpus.clear(ctx); Prefs.get(ctx).edit { clear() } }

    @Test fun offSavesNothing() {
        val src = CorpusAudioSource(ctx, FakeMic(30))
        src.start({}, {}); src.stop()
        assertEquals(0, VoiceCorpus.count(ctx))
    }

    @Test fun onSavesTheAudioAndWhatWasHeardAndTyped() {
        Prefs.get(ctx).edit { putBoolean(Prefs.SAVE_AUDIO, true) }
        var passed = 0
        val src = CorpusAudioSource(ctx, FakeMic(30))
        src.start({ passed += it.size }, {}); src.stop()
        VoiceCorpus.note("hi sarah", "Hi Sarah,")
        assertEquals(30 * 3200, passed, "the recognizer still gets every chunk")
        val wav = VoiceCorpus.dir(ctx)!!.listFiles { f -> f.extension == "wav" }!!.single()
        assertEquals(44L + 30 * 3200, wav.length())
        val b = wav.readBytes()
        assertEquals("RIFF", String(b, 0, 4)); assertEquals("data", String(b, 36, 4))
        val dataLen = java.nio.ByteBuffer.wrap(b, 40, 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).int
        assertEquals(30 * 3200, dataLen)
        assertEquals(3L, VoiceCorpus.seconds(ctx))
        val note = JSONObject(java.io.File(wav.path.removeSuffix(".wav") + ".json").readText())
        assertEquals("hi sarah", note.getString("heard"))
        assertEquals("Hi Sarah,", note.getString("typed"))
        assertEquals("voice_recognition", note.getString("mic"))
    }

    @Test fun aTapWithNothingSaidIsntKept() {
        Prefs.get(ctx).edit { putBoolean(Prefs.SAVE_AUDIO, true) }
        val src = CorpusAudioSource(ctx, FakeMic(5))
        src.start({}, {}); src.stop()
        assertEquals(0, VoiceCorpus.count(ctx))
    }

    @Test fun theVoiceSampleIsCappedAndReadBack() {
        val pcm = ByteArray(40 * 32000) { (it % 100).toByte() }
        VoiceReference.save(ctx, pcm)
        val back = VoiceReference.pcm(ctx)!!
        assertEquals(VoiceReference.MAX_SECONDS * 32000, back.size)
        assertContentEquals(pcm.copyOf(back.size), back)
        VoiceReference.forget(ctx)
        assertNull(VoiceReference.pcm(ctx))
    }
}
