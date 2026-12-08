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

    @Test fun oldPageNamesStillOpenTheRightPage() {
        assertEquals(Page.BAR, Page.named("LOOK"))
        assertEquals(Page.TYPING, Page.named("LANGUAGE"))
        assertEquals(Page.GBOARD, Page.named("GBOARD"))
        assertEquals(null, Page.named("NOPE"))
        assertEquals(Page.VOICE, Page.EXPERIMENTS.parent)
        assertEquals(Page.HELP, Page.LOGS.parent)
        assertEquals(Page.HOME, Page.BAR.parent)
    }
}
