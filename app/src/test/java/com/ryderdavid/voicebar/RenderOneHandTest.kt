package com.ryderdavid.voicebar

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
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
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Duration
import kotlin.test.Test

/** Not a check: renders the one-handed keyboard on a Fold's cover and inner screens into app/build/previews/onehand/. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RenderOneHandTest {
    @Config(qualifiers = "w411dp-h880dp-port-xxhdpi")
    @Test fun cover() = render("cover")

    @Config(qualifiers = "w411dp-h880dp-port-night-xxhdpi")
    @Test fun coverDark() = render("cover-dark")

    @Config(qualifiers = "sw600dp-w750dp-h830dp-port-xhdpi")
    @Test fun unfolded() = render("unfolded")

    private fun render(name: String) {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        Prefs.get(activity).edit { clear(); putString(Prefs.ABC_TAP, Prefs.ABC_TAP_KEYS) }
        val dock = DockView(activity, null)
        dock.listener = object : Bar.Listener {
            override fun onKey(key: Bar.Key, repeat: Boolean) {}
            override fun onSwitchKeyboard() {}
            override fun shouldCapitalize() = false
            override fun onTalkStart() = true
            override fun onFixStart() = true
        }
        dock.reloadSettings()
        activity.setContentView(dock, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val d = activity.resources.displayMetrics.density
        dock.testSetBottomInset((24 * d).toInt())
        var down = 0L
        fun idle(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
        fun relayout() {
            idle(300)
            dock.settle()
            dock.measure(View.MeasureSpec.makeMeasureSpec(dock.width, View.MeasureSpec.EXACTLY), 0)
            dock.layout(0, 0, dock.width, dock.measuredHeight)
            dock.settle()
        }
        fun touch(action: Int, p: PointF) {
            if (action == MotionEvent.ACTION_DOWN) down = SystemClock.uptimeMillis()
            val e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, p.x, p.y, 0)
            dock.dispatchTouchEvent(e); e.recycle()
        }
        val out = File("build/previews/onehand").apply { mkdirs() }
        val night = name.endsWith("dark")
        fun shot(suffix: String) {
            relayout()
            val w = dock.width
            val appH = (160 * d).toInt()
            val bmp = Bitmap.createBitmap(w, appH + dock.height, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            c.drawColor(if (night) 0xFF111318.toInt() else 0xFFF9F9FF.toInt())
            val bubble = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (night) 0xFF33353A.toInt() else 0xFFE2E2E9.toInt() }
            c.drawRoundRect(16 * d, appH - 60 * d, w - 16 * d, appH - 12 * d, 24 * d, 24 * d, bubble)
            c.save(); c.translate(0f, appH.toFloat()); dock.draw(c); c.restore()
            File(out, "$name-$suffix.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        relayout()
        val abc = dock.testItem(DockView.Act.KEYBOARD)!!
        touch(MotionEvent.ACTION_DOWN, PointF(abc.centerX(), abc.centerY())); touch(MotionEvent.ACTION_UP, PointF(abc.centerX(), abc.centerY())); idle(30)
        dock.keySuggestions = listOf("you", "see", "soon")
        dock.testKeys.hand = PopKeys.Hand.RIGHT
        shot("right")
        dock.testKeys.hand = PopKeys.Hand.LEFT
        shot("left")
        // The comma hold's menu opens the one-handed settings.
        val comma = dock.testKeys.testKey(",")!!.let { PointF(it.centerX(), it.centerY() + dock.testBarTop) }
        touch(MotionEvent.ACTION_DOWN, comma)
        dock.testKeys.testHoldNow(0)
        val menu = dock.testKeys.testChoices(0)!!.last().let { PointF(it.centerX(), it.centerY() + dock.testBarTop) }
        touch(MotionEvent.ACTION_MOVE, menu); touch(MotionEvent.ACTION_UP, menu); idle(400)
        shot("menu")
    }
}
