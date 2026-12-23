package com.ryderdavid.voicebar

import com.ryderdavid.voicebar.Prefs.InstantListen
import com.ryderdavid.voicebar.voice.AutoListenGuard
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** A text box opens in the mode last used, and what that means for the number pad and Instant Listen. */
class FieldOpeningTest {
    private fun open(instantListen: InstantListen = InstantListen.OFF, lastKeys: Boolean = false, restarting: Boolean = false,
                     fromGboard: Boolean = false, keyboard: Boolean = false, takesText: Boolean = true,
                     numbers: Boolean = false, tapped: Boolean = false) =
        FieldOpening.of(instantListen, lastKeys, restarting, fromGboard, keyboard, takesText, numbers, tapped)

    @Test fun opensInTheModeLastUsed() {
        assertEquals(FieldOpening(true, FieldOpening.SKIP_LAST_KEYS), open(lastKeys = true))
        assertEquals(FieldOpening(false, "the setting is off"), open(lastKeys = false))
    }

    @Test fun theKeyboardLastUsedNeverListensByItself() {
        for (mode in InstantListen.entries) {
            assertEquals(FieldOpening(true, FieldOpening.SKIP_LAST_KEYS), open(mode, lastKeys = true, tapped = true), "$mode")
        }
    }

    @Test fun theKeysStayDownOnARestartAWayBackFromGboardAndAPhysicalKeyboard() {
        assertFalse(open(lastKeys = true, restarting = true).keys)
        assertFalse(open(lastKeys = true, fromGboard = true).keys, "back from Gboard's button is a tap on Voice")
        assertFalse(open(lastKeys = true, keyboard = true).keys)
    }

    @Test fun instantListenOnFocusStartsWithItsSafeguards() {
        assertNull(open(InstantListen.FOCUS).skip)
        assertNotNull(open(InstantListen.FOCUS, takesText = false).skip, "never in a password box")
        assertNotNull(open(InstantListen.FOCUS, restarting = true).skip)
        assertEquals(AutoListenGuard.SKIP_KEYBOARD, open(InstantListen.FOCUS, keyboard = true).skip)
    }

    @Test fun instantListenOnTapWaitsForATapOnTheBox() {
        assertEquals(FieldOpening.SKIP_WAITING_FOR_TAP, open(InstantListen.TAP).skip)
        assertNull(open(InstantListen.TAP, tapped = true).skip)
        assertNotNull(open(InstantListen.TAP, tapped = true, takesText = false).skip)
        assertEquals(AutoListenGuard.SKIP_KEYBOARD, open(InstantListen.TAP, tapped = true, keyboard = true).skip)
    }

    @Test fun aBoxForNumbersOpensTheNumberPadAndNeverListens() {
        for (mode in InstantListen.entries) for (last in listOf(true, false)) {
            assertEquals(FieldOpening(true, FieldOpening.SKIP_NUMBERS), open(mode, lastKeys = last, numbers = true, tapped = true))
        }
        assertEquals(FieldOpening(false, FieldOpening.SKIP_NUMBERS), open(InstantListen.FOCUS, keyboard = true, numbers = true))
        assertFalse(open(restarting = true, numbers = true).keys)
        // back from Gboard's Voicebar button is a tap on Voice, numbers or not
        assertFalse(open(lastKeys = true, fromGboard = true, numbers = true).keys)
    }
}
