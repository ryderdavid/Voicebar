package com.ryderdavid.voicebar.voice

import com.ryderdavid.voicebar.voice.SpeakerCheck.Word
import org.json.JSONObject
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** voicebar-332: the speaker check keeps the words said by whoever said the voice sample. */
@RunWith(RobolectricTestRunner::class)
class SpeakerCheckTest {
    private fun w(text: String, start: Double, speaker: String?) = Word(text, start, start + 0.3, speaker)

    private val sample = listOf(w("The", 0.5, "speaker_1"), w("quick", 1.0, "speaker_1"), w("brown", 1.5, "speaker_1"), w("fox", 2.0, "speaker_1"))

    @Test fun keepsTheSampleVoiceAndDropsTheKid() {
        val dictation = listOf(w("I", 11.2, "speaker_1"), w("can", 11.5, "speaker_1"), w("Daddy", 11.6, "speaker_0"),
            w("make", 11.9, "speaker_1"), w("snack!", 12.0, "speaker_0"), w("Tuesday.", 12.4, "speaker_1"))
        val k = SpeakerCheck.keep(sample + dictation, refEnd = 10.0)
        assertNull(k.problem)
        assertEquals("I can make Tuesday.", k.text)
        assertEquals("Daddy snack!", k.dropped)
    }

    @Test fun aSampleNobodyWasHeardInGivesNothing() {
        val k = SpeakerCheck.keep(listOf(w("hello", 11.0, "speaker_0")), refEnd = 10.0)
        assertNotNull(k.problem)
    }

    @Test fun aSampleHeardAsTwoVoicesGivesNothing() {
        val mixed = listOf(w("The", 0.5, "speaker_1"), w("quick", 1.0, "speaker_0"), w("brown", 1.5, "speaker_1"), w("fox", 2.0, "speaker_0"))
        assertNotNull(SpeakerCheck.keep(mixed + w("hi", 11.0, "speaker_1"), 10.0).problem)
    }

    @Test fun aDictationWithNoneOfTheSampleVoiceGivesNothing() {
        // the sample sounded different from the dictation (another room): better to type what was heard
        val k = SpeakerCheck.keep(sample + listOf(w("hi", 11.0, "speaker_2")), 10.0)
        assertNotNull(k.problem)
        assertEquals("hi", k.dropped)
    }

    @Test fun readsScribesWordsAndSkipsSpacing() {
        val json = JSONObject("""{"words":[{"text":"Hi","start":0.1,"end":0.3,"type":"word","speaker_id":"speaker_0"},
            {"text":" ","start":0.3,"end":0.4,"type":"spacing","speaker_id":"speaker_0"},
            {"text":"there.","start":0.4,"end":0.8,"type":"word","speaker_id":"speaker_0"}]}""")
        assertEquals(listOf("Hi", "there."), SpeakerCheck.words(json).map { it.text })
    }
}
