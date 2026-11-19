package com.ryderdavid.voicebar

import android.app.Activity
import androidx.core.content.edit
import com.ryderdavid.voicebar.AppModes.Mode
import com.ryderdavid.voicebar.Prefs.InstantListen
import com.ryderdavid.voicebar.voice.AutoListenGuard
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Per-app opening modes: suggestions, the user's own choices over them, and what a box opening does in each. */
@RunWith(RobolectricTestRunner::class)
class AppModesTest {
    private fun open(mode: Mode, auto: Boolean = false, lastKeys: Boolean = false, restarting: Boolean = false,
                     fromGboard: Boolean = false, keyboard: Boolean = false, takesText: Boolean = true, numbers: Boolean = false,
                     instantListen: InstantListen = if (auto) InstantListen.FOCUS else InstantListen.OFF, tapped: Boolean = false) =
        AppModes.opening(mode, instantListen, lastKeys, restarting, fromGboard, keyboard, takesText, numbers, tapped)

    @Test fun searchSurfacesTypeAndMessagingNotesAndAssistantsTalk() {
        assertEquals(Mode.KEYS, AppModes.suggested("com.google.android.googlequicksearchbox", home = false))
        assertEquals(Mode.KEYS, AppModes.suggested("com.android.settings", home = false))
        assertEquals(Mode.KEYS, AppModes.suggested("app.lawnchair.play", home = true), "any home screen is search")
        assertEquals(Mode.LISTEN, AppModes.suggested("com.whatsapp", home = false))
        assertEquals(Mode.LISTEN, AppModes.suggested("com.fastmail.app", home = false))
        assertEquals(Mode.LISTEN, AppModes.suggested("com.anthropic.claude", home = false))
        assertEquals(Mode.LISTEN, AppModes.suggested("com.google.android.keep", home = false))
        assertNull(AppModes.suggested("com.instagram.android", home = false), "mostly search and captions")
        assertNull(AppModes.suggested("com.android.chrome", home = false))
    }

    @Test fun theUsersChoiceBeatsTheSuggestionAndUsualCanOverrideIt() {
        val prefs = Prefs.get(Robolectric.buildActivity(Activity::class.java).setup().get())
        prefs.edit { clear() }
        assertEquals(Mode.LISTEN, AppModes.of(prefs, "com.whatsapp", false))
        AppModes.set(prefs, "com.whatsapp", Mode.USUAL)
        assertEquals(Mode.USUAL, AppModes.of(prefs, "com.whatsapp", false))
        AppModes.set(prefs, "com.whatsapp", Mode.LISTEN_NOW)
        assertEquals(Mode.LISTEN_NOW, AppModes.of(prefs, "com.whatsapp", false))
        AppModes.set(prefs, "com.android.chrome", Mode.KEYS)
        AppModes.clear(prefs, "com.whatsapp")
        assertEquals(Mode.LISTEN, AppModes.of(prefs, "com.whatsapp", false))
        AppModes.clearAll(prefs)
        assertEquals(Mode.USUAL, AppModes.of(prefs, "com.android.chrome", false))
        assertEquals(Mode.USUAL, AppModes.of(prefs, null, false))
    }

    @Test fun usualIsWhatItAlwaysWas() {
        assertEquals(AppModes.Opening(true, AppModes.SKIP_LAST_KEYS), open(Mode.USUAL, auto = true, lastKeys = true))
        assertEquals(AppModes.Opening(false, null), open(Mode.USUAL, auto = true))
        assertEquals(AppModes.Opening(false, "the setting is off"), open(Mode.USUAL))
    }

    @Test fun tapOnlyRequiresAnEditorTapEvenInAnAppSetToListenImmediately() {
        for (mode in listOf(Mode.USUAL, Mode.LISTEN_NOW)) {
            assertEquals(AppModes.SKIP_WAITING_FOR_TAP, open(mode, instantListen = InstantListen.TAP).skip)
            assertNull(open(mode, instantListen = InstantListen.TAP, tapped = true).skip)
            assertTrue(open(mode, instantListen = InstantListen.TAP, tapped = true, takesText = false).skip != null)
            assertEquals(AppModes.SKIP_NUMBERS, open(mode, instantListen = InstantListen.TAP, tapped = true, numbers = true).skip)
            assertEquals(AutoListenGuard.SKIP_KEYBOARD, open(mode, instantListen = InstantListen.TAP, tapped = true, keyboard = true).skip)
        }
        assertEquals(AppModes.SKIP_KEYS_APP, open(Mode.KEYS, instantListen = InstantListen.TAP, tapped = true).skip)
        assertEquals(AppModes.SKIP_LISTEN_APP, open(Mode.LISTEN, instantListen = InstantListen.TAP, tapped = true).skip)
    }

    @Test fun tapOnlyIncludesSuggestedListeningAppsAndHonorsExplicitChoices() {
        val prefs = Prefs.get(Robolectric.buildActivity(Activity::class.java).setup().get())
        prefs.edit { clear() }
        Prefs.setInstantListen(prefs, InstantListen.TAP)
        assertEquals(Mode.LISTEN_NOW, AppModes.of(prefs, "com.whatsapp", false))
        assertEquals(Mode.KEYS, AppModes.of(prefs, "com.android.settings", false))
        AppModes.set(prefs, "com.whatsapp", Mode.LISTEN)
        assertEquals(Mode.LISTEN, AppModes.of(prefs, "com.whatsapp", false))
    }

    @Test fun aKeyboardAppOpensTheKeysAndNeverListensEvenWithAutoListenOn() {
        assertEquals(AppModes.Opening(true, AppModes.SKIP_KEYS_APP), open(Mode.KEYS, auto = true))
        // a physical keyboard: no keys on screen, and still no listening (not the held-phone probe)
        assertEquals(AppModes.Opening(false, AppModes.SKIP_KEYS_APP), open(Mode.KEYS, auto = true, keyboard = true))
        assertFalse(open(Mode.KEYS, restarting = true).keys)
        assertFalse(open(Mode.KEYS, fromGboard = true).keys, "back from Gboard's button is a tap on Voice")
    }

    @Test fun listeningModeOpensTheBarWhateverWasLastAndListensOnlyWhenAsked() {
        assertEquals(AppModes.Opening(false, AppModes.SKIP_LISTEN_APP), open(Mode.LISTEN, auto = true, lastKeys = true))
        assertEquals(AppModes.Opening(false, null), open(Mode.LISTEN_NOW, auto = false, lastKeys = true))
        // the auto-listen checks still hold
        assertTrue(open(Mode.LISTEN_NOW, takesText = false).skip != null, "never in a password box")
        assertEquals(AutoListenGuard.SKIP_KEYBOARD, open(Mode.LISTEN_NOW, keyboard = true).skip)
        assertTrue(open(Mode.LISTEN_NOW, restarting = true).skip != null)
    }

    @Test fun aBoxForNumbersOpensTheNumberPadInEveryModeAndNeverListens() {
        for (mode in Mode.entries) {
            assertEquals(AppModes.Opening(true, AppModes.SKIP_NUMBERS), open(mode, auto = true, numbers = true), "$mode")
        }
        assertEquals(AppModes.Opening(false, AppModes.SKIP_NUMBERS), open(Mode.LISTEN_NOW, keyboard = true, numbers = true))
        assertFalse(open(Mode.USUAL, restarting = true, numbers = true).keys)
        // back from Gboard's Voicebar button is a tap on Voice, numbers or not
        assertEquals(AppModes.Opening(false, AppModes.SKIP_LISTEN_APP), open(Mode.LISTEN, fromGboard = true, numbers = true))
    }
}
