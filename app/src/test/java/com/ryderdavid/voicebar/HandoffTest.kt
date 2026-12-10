package com.ryderdavid.voicebar

import androidx.test.core.app.ApplicationProvider
import com.ryderdavid.voicebar.voice.Secrets
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class HandoffTest {
    private val context get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Before fun setUp() { Secrets.allowPlaintextForTests = true }
    @After fun tearDown() { Secrets.allowPlaintextForTests = false }

    @Test fun aSetupGoesAcrossWithItsSettingsAndItsKeys() {
        Prefs.get(context).edit().putString("handoff_probe", "kept").commit()
        Secrets.put(context, Secrets.ELEVENLABS, "el-test")
        Secrets.put(context, Secrets.OPENAI, "oa-test")
        val text = Handoff.bundle(context)
        // the other install: nothing set
        Prefs.get(context).edit().clear().commit()
        Secrets.put(context, Secrets.ELEVENLABS, null); Secrets.put(context, Secrets.OPENAI, null)
        val c = Handoff.take(context, text)
        assertEquals(2, c.keys)
        assertEquals("kept", Prefs.get(context).getString("handoff_probe", null))
        assertEquals("el-test", Secrets.get(context, Secrets.ELEVENLABS))
        assertEquals("oa-test", Secrets.get(context, Secrets.OPENAI))
        assertFalse(Secrets.has(context, Secrets.GEMINI))
    }

    @Test fun somethingElseIsRefused() {
        assertFailsWith<IllegalArgumentException> { Handoff.take(context, "{\"format\":\"voicebar-settings\"}") }
        assertTrue(Backup.export(context).isNotEmpty())
    }

    @Test fun theRealKeyboardNeverOffersToCopyFromItself() {
        assertFalse(Handoff.mainInstalled(context))
        assertFalse(Handoff.available(context))
    }
}
