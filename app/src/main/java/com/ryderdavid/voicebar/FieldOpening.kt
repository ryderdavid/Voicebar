package com.ryderdavid.voicebar

import com.ryderdavid.voicebar.Prefs.InstantListen
import com.ryderdavid.voicebar.voice.AutoListenGuard

/**
 * How a text box opens: in the mode Voicebar was last in (its tap keyboard, or the voice bar),
 * whatever the app. [keys] is whether the keyboard comes up; [skip] is why it doesn't listen by
 * itself (null: it does).
 */
data class FieldOpening(val keys: Boolean, val skip: String?) {
    companion object {
        const val SKIP_LAST_KEYS = "typing on the keyboard last"
        const val SKIP_NUMBERS = "a box for numbers opens the number pad"
        const val SKIP_WAITING_FOR_TAP = "waiting for a tap on the text box"

        /**
         * Input restarting on the same box, a switch back from Gboard's button (that's a tap on
         * Voice), and a physical keyboard (the keyboard's pointless) never open the keys; otherwise
         * they open when typing was last ([lastKeys]). Listening by itself follows the Instant
         * Listen setting and [AutoListenGuard.skipReason]'s checks.
         *
         * A box for [numbers] (a quantity, a phone number, a code, a date) always opens the number
         * pad, and never listens by itself: a code or a phone number is quicker tapped than said.
         */
        fun of(
            instantListen: InstantListen, lastKeys: Boolean,
            restarting: Boolean, fromGboard: Boolean, keyboard: Boolean, takesText: Boolean,
            numbers: Boolean = false, editorTapped: Boolean = false,
        ): FieldOpening {
            if (numbers && !fromGboard) return FieldOpening(!restarting && !keyboard, SKIP_NUMBERS)
            if (lastKeys && !restarting && !fromGboard && !keyboard) return FieldOpening(true, SKIP_LAST_KEYS)
            val skip = if (instantListen == InstantListen.TAP && !editorTapped) SKIP_WAITING_FOR_TAP
                else AutoListenGuard.skipReason(instantListen != InstantListen.OFF, restarting, takesText, keyboard)
            return FieldOpening(false, skip)
        }
    }
}
