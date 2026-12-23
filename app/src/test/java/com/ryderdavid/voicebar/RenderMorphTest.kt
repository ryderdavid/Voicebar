package com.ryderdavid.voicebar

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.core.content.edit
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Duration
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * voicebar-aep: tapping ABC morphs the voice bar into the keyboard, and the keyboard's close morphs it
 * back, in about a third of a second. Checks the morph starts, ends at the keyboard (or the bar), and
 * doesn't play when a field opens the keyboard by itself. Writes frames to app/build/previews/morph/.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RenderMorphTest {
    @Config(qualifiers = "w412dp-h915dp-port-xhdpi")
    @Test fun light() = render("light")

    @Config(qualifiers = "w412dp-h915dp-port-night-xhdpi")
    @Test fun dark() = render("dark")

    /** Pixels that differ by more than a shade between two frames, lined up at their bottoms (the window may shrink). */
    private fun changed(a: Bitmap, b: Bitmap): Int {
        val h = minOf(a.height, b.height)
        var n = 0
        for (y in 0 until h) for (x in 0 until minOf(a.width, b.width)) {
            val p = a.getPixel(x, a.height - h + y); val q = b.getPixel(x, b.height - h + y)
            if (maxOf(abs((p shr 16 and 255) - (q shr 16 and 255)), abs((p shr 8 and 255) - (q shr 8 and 255)), abs((p and 255) - (q and 255))) > 12) n++
        }
        return n
    }

    private fun render(mode: String) {
        val out = File("build/previews/morph").apply { mkdirs() }
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        Prefs.get(activity).edit { clear(); putString(Prefs.ABC_TAP, Prefs.ABC_TAP_KEYS) }
        val dock = DockView(activity, null)
        dock.listener = object : Bar.Listener {
            override fun onKey(key: Bar.Key, repeat: Boolean) {}
            override fun onSwitchKeyboard() {}
            override fun onTalkStart() = true
        }
        dock.reloadSettings()
        activity.setContentView(dock, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val looper = shadowOf(Looper.getMainLooper())
        fun measure() {
            dock.measure(View.MeasureSpec.makeMeasureSpec(dock.width, View.MeasureSpec.EXACTLY), 0)
            dock.layout(0, 0, dock.width, dock.measuredHeight)
        }
        looper.idleFor(Duration.ofMillis(300)); dock.settle(); measure(); dock.settle()
        var down = 0L
        fun ev(action: Int, x: Float, y: Float) {
            val t = SystemClock.uptimeMillis()
            if (action == MotionEvent.ACTION_DOWN) down = t
            MotionEvent.obtain(down, t, action, x, y, 0).also { dock.dispatchTouchEvent(it); it.recycle() }
        }
        fun tap(a: DockView.Act) { val r = dock.testItem(a)!!; ev(MotionEvent.ACTION_DOWN, r.centerX(), r.centerY()); ev(MotionEvent.ACTION_UP, r.centerX(), r.centerY()) }
        // every frame drawn, as the phone would; kept at the first frame past each time, named by the real time
        fun play(name: String, ms: Int, keep: List<Int>) {
            measure()
            var lastMorph: Bitmap? = null
            var handoff: Bitmap? = null
            val t0 = SystemClock.uptimeMillis()
            var bmp = Bitmap.createBitmap(dock.width, dock.height, Bitmap.Config.ARGB_8888)
            var next = 0
            while (SystemClock.uptimeMillis() - t0 < ms) {
                if (bmp.height != dock.height) { measure(); bmp = Bitmap.createBitmap(dock.width, dock.height, Bitmap.Config.ARGB_8888) }
                bmp.eraseColor(0)
                dock.draw(Canvas(bmp))
                // the frame just drawn was the morph's if it's still on (it only ends at the start of a frame)
                val wasMorphing = dock.testMorph.second
                val at = SystemClock.uptimeMillis() - t0
                // the hand-off from the morph's drawing to the plain keyboard or bar
                if (wasMorphing) lastMorph = bmp.copy(Bitmap.Config.ARGB_8888, false)
                else if (lastMorph != null && handoff == null) {
                    handoff = bmp.copy(Bitmap.Config.ARGB_8888, false)
                    File(out, "$mode-$name-handoff-a.png").outputStream().use { lastMorph!!.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    File(out, "$mode-$name-handoff-b.png").outputStream().use { handoff!!.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    // the plain keyboard (or bar) takes over without a visible change: no blink at the end
                    assertEquals(0, changed(lastMorph!!, handoff!!), "$name: the last morph frame and the first plain one differ")
                }
                if (next < keep.size && at >= keep[next]) {
                    File(out, "$mode-$name-${"%03d".format(at)}ms.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    while (next < keep.size && at >= keep[next]) next++
                }
                looper.idleFor(Duration.ofMillis(8))
            }
        }
        val frames = listOf(0, 30, 60, 90, 120, 160, 220, 400)
        tap(DockView.Act.KEYBOARD)
        assertTrue(dock.testMorph.second, "a tap on ABC morphs")
        play("open", 600, frames)
        assertEquals(1f to false, dock.testMorph, "settled on the keyboard")
        dock.openKeys(true)
        // back to the bar: the keyboard's own close
        dock.testCloseKeys()
        assertTrue(dock.testMorph.second, "closing morphs back")
        play("close", 600, frames)
        assertEquals(0f to false, dock.testMorph, "settled on the bar")
        // a field opening in keyboard mode: no morph
        dock.openKeys(true)
        assertFalse(dock.testMorph.second, "a field opening the keyboard doesn't morph")
        assertEquals(1f, dock.testMorph.first)
    }
}
