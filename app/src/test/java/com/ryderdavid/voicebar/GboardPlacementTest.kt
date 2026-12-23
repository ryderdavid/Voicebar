package com.ryderdavid.voicebar

import android.graphics.Rect
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The second look at a button placed soon after Gboard opened. */
@RunWith(RobolectricTestRunner::class)
class GboardPlacementTest {
    private val body = Rect(0, 1000, 1200, 1900)
    private val sliding = Rect(0, 1600, 1200, 2500)
    private val mic = Rect(1080, 1000, 1200, 1120)
    private val low = Rect(1080, 1600, 1200, 1720)

    private fun wrong(bodyThen: Rect, spotThen: Rect?, spotNow: Rect?, native: Boolean) =
        GboardGeometry.placedWrong(bodyThen, spotThen, body, spotNow, native, 10)

    @Test fun aButtonAlreadyOverTheMicStays() {
        assertFalse(wrong(body, mic, Rect(mic).apply { offset(2, 1) }, true))
        // the keys' tree arriving late changes the body, not the spot
        assertFalse(wrong(sliding, mic, mic, true))
    }

    @Test fun aButtonPlacedWhileGboardWasSlidingIsMoved() {
        assertTrue(wrong(sliding, low, mic, true))
        assertTrue(wrong(sliding, low, mic, false))
    }

    @Test fun suggestionsReplacingTheToolbarDoNotMoveIt() {
        assertFalse(wrong(body, mic, Rect(900, 1000, 1020, 1120), false))
        assertFalse(wrong(body, mic, null, false))
    }

    @Test fun gboardsOwnMicTurningUpReplacesAGuessOrTheBubble() {
        assertTrue(wrong(body, Rect(900, 1000, 1020, 1120), mic, true))
        assertTrue(wrong(body, null, mic, true))
        assertFalse(wrong(body, null, null, false))
    }
}
