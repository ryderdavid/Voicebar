package com.ryderdavid.voicebar.voice

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.ryderdavid.voicebar.Prefs
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.*

@RunWith(RobolectricTestRunner::class)
class LiveSelectionTest {
    @Test fun savedChoiceUsesOnlyItsOwnCredential() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = Prefs.get(context)
        Secrets.allowPlaintextForTests = true
        try {
            assertNull(LiveSpeech.selected(context))
            Secrets.put(context, Secrets.ELEVENLABS, "other")
            for (engine in LiveSpeech.entries) {
                prefs.edit().putString(Prefs.SPEECH_ENGINE, engine.id).commit()
                val saved = assertNotNull(LiveSpeech.selected(context))
                assertEquals(engine, saved)
                assertFalse(Secrets.has(context, saved.keyName))
                assertTrue(Secrets.put(context, saved.keyName, saved.id))
                assertEquals(engine.id, Secrets.get(context, saved.keyName))
            }
            for (existing in listOf(Prefs.ENGINE_GEMINI, Prefs.ENGINE_ELEVENLABS, Prefs.ENGINE_PARAKEET)) {
                prefs.edit().putString(Prefs.SPEECH_ENGINE, existing).commit()
                assertNull(LiveSpeech.selected(context))
            }
        } finally {
            Secrets.allowPlaintextForTests = false
        }
    }
}
