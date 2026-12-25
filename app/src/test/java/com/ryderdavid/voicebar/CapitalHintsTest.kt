package com.ryderdavid.voicebar

import android.graphics.RectF
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Capitals keep their rows' corner hints (the top row's digits, the accents), set a little lower. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CapitalHintsTest {
    private val s = 2.625f

    private fun keyboard(width: Float = 411f): PopKeys = PopKeys(object : PopKeys.Host {
        override fun dp(v: Float) = v * s
        override fun post(r: Runnable, delayMs: Long) {}
        override fun cancel(r: Runnable) {}
        override fun invalidate() {}
        override fun haptic(type: Int) {}
        override fun type(text: String) {}
        override fun key(key: Bar.Key, repeat: Boolean) {}
        override fun suggest(word: String) {}
        override fun close() {}
        override fun menu(anchor: RectF) {}
        override fun gboard() {}
        override fun string(res: Int): String = ApplicationProvider.getApplicationContext<android.content.Context>().getString(res)
    }).also { it.layout(RectF(0f, 0f, width * s, 280 * s)) }

    @Test fun lowerCaseHintsStayWhereTheyAre() {
        for (row in listOf(false, true)) {
            val keys = keyboard().apply { numberRow = row }
            assertEquals(0f, keys.testHintDrop("q"))
            assertEquals(0f, keys.testHintDrop("a"))
        }
    }

    @Test fun capitalsKeepTheirHintsALittleLower() {
        for (row in listOf(false, true)) {
            val keys = keyboard().apply { numberRow = row; autoCap = true }
            assertTrue(keys.upper)
            for (k in listOf("q", "a", "z")) {
                val drop = assertNotNull(keys.testHintDrop(k), "the $k row keeps its hints in capitals (number row $row)")
                assertTrue(drop >= 0f && drop <= keys.testKey(k)!!.height() * PopKeys.HINT_MAX_DROP, "$k lowered $drop")
            }
        }
    }
}
