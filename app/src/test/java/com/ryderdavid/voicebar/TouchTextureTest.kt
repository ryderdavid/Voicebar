package com.ryderdavid.voicebar

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** voicebar-h1rk: the sparkling wash under a finger. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TouchTextureTest {
    private val bounds = RectF(20f, 20f, 180f, 80f)
    private var asked = 0
    private val texture = TouchTexture { asked++ }

    private fun frame(key: Any, held: Boolean, now: Long): Bitmap = Bitmap.createBitmap(200, 100, Bitmap.Config.ARGB_8888).also {
        it.eraseColor(Color.BLACK)
        texture.draw(Canvas(it), key, bounds, 30f, null, Color.WHITE, held, now, 2f)
    }

    private fun lit(b: Bitmap): Int { var n = 0; for (x in 0 until b.width) for (y in 0 until b.height) if (b.getPixel(x, y) != Color.BLACK) n++; return n }

    @Test fun `a touch spreads inside its button only, sparkles, and is gone after the finger lifts`() {
        texture.touch("voice", 60f, 50f, 160f, 1_000)
        assertEquals(1, asked)
        val early = frame("voice", held = true, now = 1_030)
        val spread = frame("voice", held = true, now = 1_200)
        assertTrue(lit(early) > 0, "something is drawn at once")
        assertTrue(lit(spread) > lit(early), "it spreads")
        // nothing outside the button, corners included
        assertEquals(Color.BLACK, spread.getPixel(5, 50))
        assertEquals(Color.BLACK, spread.getPixel(100, 90))
        assertEquals(Color.BLACK, spread.getPixel(21, 21))
        // sparkles: the wash isn't one flat tone
        val tones = HashSet<Int>().also { s -> for (x in 30 until 170) for (y in 25 until 75) s += spread.getPixel(x, y) }
        System.getenv("VOICEBAR_TEXTURE_PNG")?.let { path -> java.io.File(path).outputStream().use { o -> Bitmap.createScaledBitmap(frame("voice", held = true, now = 1_120), 1000, 500, false).compress(Bitmap.CompressFormat.PNG, 100, o) } }
        assertTrue(tones.size > 3, "sparkles over the wash (${tones.size} tones)")
        // another button's drawing shows none of it
        assertEquals(0, lit(frame("abc", held = false, now = 1_200)))
        // lifted: it fades and ends, and stops asking for frames
        frame("voice", held = false, now = 1_300)
        assertTrue(texture.active)
        assertEquals(0, lit(frame("voice", held = false, now = 1_300 + 400)))
        assertFalse(texture.active)
    }

    @Test fun `switched off, a touch draws nothing`() {
        texture.enabled = false
        texture.touch("voice", 60f, 50f, 160f, 1_000)
        assertFalse(texture.active)
        assertEquals(0, asked)
    }

    @Test fun theSystemRippleGrowsToHalfHoldsWhileHeldAndRunsOutAfterRelease() {
        val p = RippleSparkle.Companion::progress
        assertEquals(0f, p(0f, -1f), 0.001f)
        assertEquals(0.5f, p(450f, -1f), 0.001f)
        assertEquals(0.5f, p(5000f, -1f), 0.001f) // held: it waits at half
        // a quick tap, let go at 100 ms: it still finishes growing before it runs out
        assertTrue(p(300f, 200f) < 0.5f)
        assertEquals(0.5f, p(450f, 350f), 0.001f)
        assertEquals(0.75f, p(450f + 187.5f, 350f + 187.5f), 0.001f)
        assertEquals(1f, p(450f + 375f, 350f + 375f), 0.001f)
        // let go after a long hold: the second half starts at once
        assertEquals(0.75f, p(2000f + 187.5f, 187.5f), 0.001f)
    }
}
