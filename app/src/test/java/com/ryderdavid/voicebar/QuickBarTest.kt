package com.ryderdavid.voicebar

import android.app.Activity
import android.graphics.PointF
import android.graphics.RectF
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.core.content.edit
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** voicebar-55y: the shortcut row on the docked voice bar (not the keyboard). */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w400dp-h860dp-port-xxhdpi")
class QuickBarTest {
    private lateinit var activity: Activity
    private lateinit var dock: DockView
    private val got = mutableListOf<String>()
    private var downTime = 0L
    private val d get() = activity.resources.displayMetrics.density

    @Before fun setUp() {
        activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        Prefs.get(activity).edit { clear() }
        dock = DockView(activity, null)
        dock.testSetBottomInset(0)
        dock.listener = object : Bar.Listener {
            override fun onKey(key: Bar.Key, repeat: Boolean) { got += "key:$key" }
            override fun onSwitchKeyboard() {}
            override fun onEdit(action: Bar.EditAction) { got += "edit:$action" }
            override fun onToggleFilter() { got += "filter" }
            override fun onRepeatDictation() { got += "repeat" }
            override fun onKeysShown(open: Boolean) { got += if (open) "keys open" else "keys closed" }
        }
        dock.reloadSettings()
        activity.setContentView(dock, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        idle(0)
        relayout()
    }

    private fun idle(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    private fun relayout() {
        idle(50)
        dock.settle()
        dock.measure(View.MeasureSpec.makeMeasureSpec(dock.width, View.MeasureSpec.EXACTLY), 0)
        dock.layout(0, 0, dock.width, dock.measuredHeight)
        dock.settle()
        idle(20)
    }
    private fun touch(action: Int, p: PointF) {
        if (action == MotionEvent.ACTION_DOWN) downTime = SystemClock.uptimeMillis()
        val e = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, p.x, p.y, 0)
        dock.dispatchTouchEvent(e); e.recycle()
    }
    private fun rect(k: QuickKey?): RectF = dock.testQuickRects.first { it.first == k }.second
    private fun tapAt(r: RectF) { val p = PointF(r.centerX(), r.centerY()); touch(MotionEvent.ACTION_DOWN, p); touch(MotionEvent.ACTION_UP, p); idle(20) }

    @Test fun theRowSitsJustAboveTheBarsButtonsAndAddsItsHeight() {
        val withRow = dock.height
        val r = rect(QuickKey.SELECT_ALL)
        assertEquals(dock.testBarTop, r.bottom, 0.5f, "right above the bar's buttons")
        assertEquals(32f * d, r.height(), 1f)
        Prefs.get(activity).edit { putBoolean(Prefs.QUICK_ROW, false) }
        dock.reloadSettings(); relayout()
        assertTrue(dock.testQuickRects.isEmpty())
        assertEquals((32f * d).toInt(), withRow - dock.height, "the row's own height and no more")
    }

    @Test fun editKeysFromTheLeftFilterAndMoreAtTheRightEnd() {
        val order = dock.testQuickRects.sortedBy { it.second.left }.map { it.first }
        assertEquals(listOf(QuickKey.SELECT_ALL, QuickKey.CUT, QuickKey.COPY, QuickKey.PASTE, QuickKey.UNDO, QuickKey.FILTER, null), order)
        assertEquals(rect(null).left, rect(QuickKey.FILTER).right, 0.5f)
    }

    @Test fun theKeysAreSpreadEvenlyHoweverManyThereAre() {
        for (keys in listOf(QuickKey.DEFAULT, listOf(QuickKey.PASTE, QuickKey.UNDO), listOf(QuickKey.FILTER))) {
            Prefs.get(activity).edit { putString(Prefs.QUICK_KEYS, QuickKey.save(keys)) }
            dock.reloadSettings(); relayout()
            val centers = dock.testQuickRects.map { it.second.centerX() }.sorted()
            assertEquals(keys.size + 1, centers.size, "the keys and ⋯")
            val gaps = centers.zipWithNext { a, b -> b - a }
            assertTrue(gaps.all { kotlin.math.abs(it - gaps.first()) < 1f }, "equal spacing: $gaps")
            val first = dock.testQuickRects.minOf { it.second.left }; val last = dock.testQuickRects.maxOf { it.second.right }
            assertEquals(dock.width - last, first, 1f, "the same margin at both ends")
        }
    }

    @Test fun tapsDoWhatTheySay() {
        dock.hasSelection = false
        dock.canPaste = true
        tapAt(rect(QuickKey.CUT)); tapAt(rect(QuickKey.COPY))
        assertTrue(got.isEmpty(), "nothing selected: Cut and Copy do nothing ($got)")
        tapAt(rect(QuickKey.SELECT_ALL))
        assertEquals(listOf("edit:SELECT_ALL", "edit:COPY"), got, "nothing selected: select all and copy, one tap")
        got.clear()
        dock.hasSelection = true
        tapAt(rect(QuickKey.SELECT_ALL)); tapAt(rect(QuickKey.CUT)); tapAt(rect(QuickKey.PASTE)); tapAt(rect(QuickKey.UNDO)); tapAt(rect(QuickKey.FILTER))
        assertEquals(listOf("edit:SELECT_ALL", "edit:CUT", "edit:PASTE", "key:UNDO", "filter"), got)
    }

    @Test fun theHandleAboveTheRowStillOpensTheKeyboardAndTheRowGoesWithTheBar() {
        val top = dock.testQuickRects.first().second.top
        val start = PointF(dock.width / 2f, top - 9 * d)
        val end = PointF(start.x, start.y - 24 * d)
        touch(MotionEvent.ACTION_DOWN, start); touch(MotionEvent.ACTION_MOVE, end); touch(MotionEvent.ACTION_UP, end)
        relayout()
        assertEquals(DockView.Drawer.KEYS, dock.drawer)
        assertTrue(dock.testQuickRects.isEmpty(), "not on the keyboard")
    }
}
