package com.ryderdavid.voicebar

import android.graphics.Color
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
class DragHandleTest {
    @Test fun matchesTheM3DragHandleSpec() {
        assertEquals(32f, DragHandle.WIDTH_DP)
        assertEquals(4f, DragHandle.HEIGHT_DP)
        assertEquals(0.4f, DragHandle.ALPHA)
    }

    @Test fun drawsAtFortyPercentOfTheInkScaledByTheFade() {
        assertEquals(102, Color.alpha(DragHandle.color(Color.BLACK, 1f)))
        assertEquals(51, Color.alpha(DragHandle.color(Color.BLACK, 0.5f)))
        assertEquals(0, Color.alpha(DragHandle.color(Color.BLACK, 0f)))
    }
}
