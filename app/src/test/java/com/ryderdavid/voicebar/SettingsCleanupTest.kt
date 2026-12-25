package com.ryderdavid.voicebar

import androidx.test.core.app.ApplicationProvider
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** voicebar-cjht: the settings split's choices and the settings that became automatic. */
@RunWith(RobolectricTestRunner::class)
class SettingsCleanupTest {
    private val context get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test fun oneCorrectionChoiceInPlaceOfTwoSwitches() {
        val p = Prefs.get(context).apply { edit().clear().commit() }
        assertEquals(Prefs.Correction.AS_YOU_TYPE, Prefs.correction(p), "the default, as before")
        for (c in Prefs.Correction.entries) { Prefs.setCorrection(p, c); assertEquals(c, Prefs.correction(p)) }
        Prefs.setCorrection(p, Prefs.Correction.CLOUD)
        assertFalse(p.getBoolean(Prefs.INSTANT_ONLY, true)); assertTrue(p.getBoolean(Prefs.CLOUD_TYPING, false))
        Prefs.setCorrection(p, Prefs.Correction.SENTENCE)
        assertFalse(p.getBoolean(Prefs.INSTANT_ONLY, true)); assertFalse(p.getBoolean(Prefs.CLOUD_TYPING, true))
    }

    @Test fun settingsThatLeftTheScreenGoBackToTheirDefaultOnce() {
        val p = Prefs.get(context).apply { edit().clear().commit() }
        p.edit().putBoolean(Prefs.SPEECH_FALLBACK, false).putBoolean(Prefs.SCREEN_CONTEXT, false).putBoolean(Prefs.LEARN, false)
            .putBoolean(Prefs.DICT_KEYTERMS, false).putBoolean(Prefs.SEND_FINDER, false).putInt(Prefs.VOICEPRINT_STRENGTH, 5)
            .putInt(Prefs.CHILD_FILTER_STRENGTH, 1).putBoolean(Prefs.AUTOCORRECT, false).commit()
        Prefs.retireSettings(context)
        for (k in listOf(Prefs.SPEECH_FALLBACK, Prefs.SCREEN_CONTEXT, Prefs.LEARN, Prefs.DICT_KEYTERMS, Prefs.SEND_FINDER, Prefs.VOICEPRINT_STRENGTH, Prefs.CHILD_FILTER_STRENGTH))
            assertFalse(p.contains(k), k)
        assertTrue(Prefs.DEFAULT_SEND_FINDER, "finding the send button is on")
        assertFalse(p.getBoolean(Prefs.AUTOCORRECT, true), "settings still on screen keep what was chosen")
        // only once: something stored later stays
        p.edit().putBoolean(Prefs.LEARN, false).commit()
        Prefs.retireSettings(context)
        assertFalse(p.getBoolean(Prefs.LEARN, true))
    }

    /** voicebar-495c.1: removed features leave nothing behind: their settings, the AssemblyAI key, the voiceprint and its model. */
    @Test fun removedFeaturesAreForgottenOnce() {
        val p = Prefs.get(context).apply { edit().clear().commit() }
        val removed = listOf("child_filter_on", "assemblyai_dictation", "auto_listen_chat_care", "voiceprint_on", "send_hold", "send_check")
        p.edit().apply { removed.forEach { putBoolean(it, true) } }.commit()
        com.ryderdavid.voicebar.voice.Secrets.allowPlaintextForTests = true
        com.ryderdavid.voicebar.voice.Secrets.put(context, com.ryderdavid.voicebar.voice.Secrets.RETIRED_ASSEMBLYAI, "aai-key")
        java.io.File(context.filesDir, "voiceprint.bin").writeBytes(byteArrayOf(1, 2))
        val model = java.io.File(context.noBackupFilesDir, "speaker-eres2net").apply { mkdirs(); resolve("m.onnx").writeBytes(byteArrayOf(3)) }
        Prefs.retireSettings(context)
        for (k in removed) assertFalse(p.contains(k), k)
        assertFalse(com.ryderdavid.voicebar.voice.Secrets.has(context, com.ryderdavid.voicebar.voice.Secrets.RETIRED_ASSEMBLYAI))
        assertFalse(java.io.File(context.filesDir, "voiceprint.bin").exists())
        assertFalse(model.exists())
        com.ryderdavid.voicebar.voice.Secrets.allowPlaintextForTests = false
    }

    @Test fun oldPageNamesStillOpenTheRightPage() {
        assertEquals(Page.BAR, Page.named("LOOK"))
        assertEquals(Page.TYPING, Page.named("LANGUAGE"))
        assertEquals(Page.GBOARD, Page.named("GBOARD"))
        assertEquals(null, Page.named("NOPE"))
        assertEquals(Page.HOME, Page.EXPERIMENTS.parent)
        assertEquals(Page.HELP, Page.LOGS.parent)
        assertEquals(Page.HOME, Page.BAR.parent)
    }
}
