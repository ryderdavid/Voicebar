package com.ryderdavid.voicebar

import android.app.Activity
import android.graphics.PointF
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
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The mode last chosen (Voicebar's keyboard, or the voice bar) is remembered, and leaving a field doesn't change it. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h880dp-port-xxhdpi")
class LastModeTest {
    @Test fun theKeyboardIsRememberedUntilItsPutAwayByChoice() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val prefs = Prefs.get(activity)
        prefs.edit { clear(); putString(Prefs.ABC_TAP, Prefs.ABC_TAP_KEYS) }
        val dock = DockView(activity, null)
        dock.listener = object : Bar.Listener {
            override fun onKey(key: Bar.Key, repeat: Boolean) {}
            override fun onSwitchKeyboard() {}
        }
        dock.reloadSettings()
        activity.setContentView(dock, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        fun idle() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300))
        fun relayout() {
            idle(); dock.settle()
            dock.measure(View.MeasureSpec.makeMeasureSpec(dock.width, View.MeasureSpec.EXACTLY), 0)
            dock.layout(0, 0, dock.width, dock.measuredHeight); dock.settle()
        }
        fun tap(p: PointF) {
            val t = SystemClock.uptimeMillis()
            MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, p.x, p.y, 0).also { dock.dispatchTouchEvent(it); it.recycle() }
            MotionEvent.obtain(t, t + 40, MotionEvent.ACTION_UP, p.x, p.y, 0).also { dock.dispatchTouchEvent(it); it.recycle() }
            idle()
        }
        relayout()
        val abc = dock.testItem(DockView.Act.KEYBOARD)!!.let { PointF(it.centerX(), it.centerY()) }
        assertFalse(prefs.getBoolean(Prefs.LAST_MODE_KEYS, false))
        tap(abc)
        assertTrue(prefs.getBoolean(Prefs.LAST_MODE_KEYS, false), "ABC opened the keyboard")
        dock.reset() // the field closed
        assertTrue(prefs.getBoolean(Prefs.LAST_MODE_KEYS, false), "leaving the field keeps it")
        dock.openKeys() // the next field opens in it
        relayout()
        // put away by hand: the handle pulled down
        val h = dock.testKeys.testHandle
        val x = h.centerX(); val y = h.centerY() + dock.testBarTop
        val t = SystemClock.uptimeMillis()
        MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, x, y, 0).also { dock.dispatchTouchEvent(it); it.recycle() }
        for (i in 1..10) MotionEvent.obtain(t, t + i * 16L, MotionEvent.ACTION_MOVE, x, y + i * 30f, 0).also { dock.dispatchTouchEvent(it); it.recycle() }
        MotionEvent.obtain(t, t + 200, MotionEvent.ACTION_UP, x, y + 300f, 0).also { dock.dispatchTouchEvent(it); it.recycle() }
        idle()
        assertFalse(prefs.getBoolean(Prefs.LAST_MODE_KEYS, false), "closed by choice: the voice bar next time")
    }
}
