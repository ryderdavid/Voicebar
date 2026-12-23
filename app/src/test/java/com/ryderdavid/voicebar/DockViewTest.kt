package com.ryderdavid.voicebar

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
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
import org.robolectric.annotation.GraphicsMode
import java.time.Duration
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w400dp-h860dp-port-xxhdpi")
class DockViewTest {
    private lateinit var activity: Activity
    private lateinit var dock: DockView
    private val keys = mutableListOf<Any>()
    private val edits = mutableListOf<Bar.EditAction>()
    private val talk = mutableListOf<String>()
    /** DockView's SWIPE_CONFIRM_MS: how long a swipe stays at its mark before letting go acts. */
    private val SWIPE_HOLD_MS = 300L
    private val stick = mutableListOf<String>()
    private val dictationActions = mutableListOf<String>()
    private val typed = mutableListOf<String>()
    private var capitalize = false
    private var settings = false
    private var picker = false
    private var cleared = false
    private var style: Boolean? = null
    private var gboard = false
    private var toGboard = 0
    private var downTime = 0L

    @Before fun setUp() {
        activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        // a tap on ABC opens Voicebar's keyboard here, as most of these tests are about it; the default is Gboard
        // the shortcut row (voicebar-55y) moves the handle up; its own tests are in QuickBarTest
        Prefs.get(activity).edit { clear(); putBoolean(Prefs.QUICK_ROW, false); putString(Prefs.ABC_TAP, Prefs.ABC_TAP_KEYS) }
        dock = DockView(activity, null)
        dock.testSetBottomInset(0)
        dock.listener = object : Bar.Listener {
            override fun onKey(key: Bar.Key, repeat: Boolean) { keys.add(key) }
            override fun onSwitchKeyboard() { picker = true }
            override fun onOpenSettings() { settings = true }
            override fun onEdit(action: Bar.EditAction) { edits.add(action) }
            override fun onDeleteAll() { cleared = true }
            override fun onSwitchToGboard() { toGboard++ }
            override fun onHideKeyboard() { talk.add("hide") }
            override fun onTypeAfterTalk() { talk.add("type") }
            override fun onSendAfterTalk() { talk.add("send") }
            override fun onDismissCommand() { talk.add("dismiss") }
            override fun shouldCapitalize() = capitalize
            override fun onTalkStart(): Boolean { talk.add("start"); return true }
            override fun onFixStart(): Boolean { talk.add("fix"); return true }
            override fun onTalkEnd(cancel: Boolean) { talk.add(if (cancel) "cancel" else "end") }
            override fun onTalkFinish(polish: Boolean) { talk.add(if (polish) "polish" else "end") }
            override fun onQuiet() { talk.add("quiet") }
            override fun onTalkHold(held: Boolean) { talk.add(if (held) "hold" else "go on") }
            override fun onStickStart() { stick.add("start") }
            override fun onStickStep(cols: Int, lines: Int, selecting: Boolean) { stick.add("step $cols $lines ${if (selecting) "sel" else "aim"}") }
            override fun onStickTap() { stick.add("tap") }
            override fun onStickSelect() { stick.add("select") }
            override fun onDictation(action: Bar.DictationAction, time: Long) { dictationActions.add("$action $time") }
            override fun onRepeatDictation() { dictationActions.add("repeat") }
            override fun onText(text: String) { typed.add(text) }
            override fun onKeysShown(open: Boolean) { talk.add(if (open) "keys open" else "keys closed") }
            override fun onStickEnd() { stick.add("end") }
        }
        dock.reloadSettings()
        activity.setContentView(dock, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        idle(0)
    }

    private val d get() = activity.resources.displayMetrics.density
    private fun idle(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    private fun touch(action: Int, p: PointF) {
        if (action == MotionEvent.ACTION_DOWN) downTime = SystemClock.uptimeMillis()
        val e = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, p.x, p.y, 0)
        dock.dispatchTouchEvent(e); e.recycle()
    }
    private fun at(act: DockView.Act, ch: Char = ' '): PointF {
        val r: RectF = assertNotNull(dock.testItem(act, ch), "$act is on screen")
        return PointF(r.centerX(), r.centerY())
    }
    private fun tap(act: DockView.Act, ch: Char = ' ') { val p = at(act, ch); touch(MotionEvent.ACTION_DOWN, p); touch(MotionEvent.ACTION_UP, p); idle(20) }
    private fun flickUpFrom(act: DockView.Act) {
        val key = at(act)
        val up = PointF(key.x, key.y - 40 * d)
        touch(MotionEvent.ACTION_DOWN, key)
        touch(MotionEvent.ACTION_MOVE, up)
        touch(MotionEvent.ACTION_UP, up)
        relayout()
    }
    /** Taps ☰, then [k] in its list (a [DockView.MenuItem] or [DockView.MenuEdit]). */
    private fun menu(k: Any) {
        if (!dock.testMenu) { tap(DockView.Act.MORE); relayout() }
        val p = assertNotNull(dock.testMenuAt(k), "$k is in the menu")
        touch(MotionEvent.ACTION_DOWN, p); touch(MotionEvent.ACTION_UP, p); idle(20)
        relayout()
    }
    /** Pulls the keyboard's handle down, far enough to close it. */
    private fun pullKeysDown() {
        val h = dock.testKeys.testHandle
        val from = PointF(h.centerX(), h.centerY() + dock.testBarTop)
        val to = PointF(from.x, from.y + 120 * d)
        touch(MotionEvent.ACTION_DOWN, from); touch(MotionEvent.ACTION_MOVE, to); touch(MotionEvent.ACTION_UP, to); idle(20)
    }
    private fun keysMenuKey() = dock.testKeys.testKind(PopKeys.Kind.MENU)!!.let { PointF(it.centerX(), it.centerY() + dock.testBarTop) }

    private fun relayout() {
        idle(50)
        dock.settle()
        dock.measure(View.MeasureSpec.makeMeasureSpec(dock.width, View.MeasureSpec.EXACTLY), 0)
        dock.layout(0, 0, dock.width, dock.measuredHeight)
        dock.settle()
        idle(20)
    }

    @Test fun atRestSevenButtonsInOneRowWithVoiceTheWideOne() {
        assertEquals((70 * d).toInt(), dock.height)
        val order = listOf(DockView.Act.MORE, DockView.Act.SPACE_ALT, DockView.Act.CURSOR, DockView.Act.KEYBOARD, DockView.Act.MIC, DockView.Act.BACKSPACE, DockView.Act.ENTER)
        val rects = order.map { assertNotNull(dock.testItem(it), "$it") }
        rects.zipWithNext().forEach { (a, b) -> assertTrue(a.right < b.left, "⋮ · space · Cursor ABC Voice · ⌫ · ↵") }
        rects.forEachIndexed { i, it -> assertEquals(rects[0].width() * (if (i == 4) 1.6f /* Voice's weight */ else 1f), it.width(), 0.5f, "Voice is the group's main button") }
        assertTrue(rects.first().left < 8 * d && rects.last().right > dock.width - 8 * d, "edge to edge")
        dock.testSetBottomInset((24 * d).toInt())
        relayout()
        assertEquals((94 * d).toInt(), dock.height, "plus the navigation area under it, in the same surface")
    }

    private fun floating(collapsed: Boolean = false) {
        Prefs.get(activity).edit().putString(Prefs.BAR_STYLE, Prefs.BAR_STYLE_FLOATING).putBoolean(Prefs.BAR_COLLAPSED, collapsed).commit()
        dock.reloadSettings()
        relayout()
    }

    @Test fun dockedIsNotCollapsible() {
        assertFalse(dock.testCollapsed)
        assertNull(dock.testCollapsedPill())
        tap(DockView.Act.MORE); relayout()
        assertFalse(DockView.MenuItem.COLLAPSE in dock.testMenuItems())
        assertTrue(DockView.MenuItem.FLOAT in dock.testMenuItems())
    }

    @Test fun floatingIsASmallPillOfMenuCursorAbcVoiceAndOneOwnKey() {
        val docked = assertNotNull(dock.testItem(DockView.Act.MORE))
        floating()
        assertEquals(activity.resources.displayMetrics.heightPixels, dock.height, "the whole screen, see-through: it can be moved anywhere")
        val (content, touch) = assertNotNull(dock.floatingInsets())
        val order = listOf(DockView.Act.GRIP, DockView.Act.MORE, DockView.Act.CURSOR, DockView.Act.KEYBOARD, DockView.Act.MIC, DockView.Act.ENTER)
        val rects = order.map { assertNotNull(dock.testItem(it), "$it") }
        rects.zipWithNext().forEach { (a, b) -> assertTrue(a.right < b.left, "⠿ · ☰ · Cursor · ABC · Voice · own key") }
        rects.drop(1).forEach { assertEquals(docked.width(), it.width(), 0.5f, "the docked keys' size") }
        assertEquals(docked.height(), rects[1].height(), 0.5f)
        // parked at the bottom: the app sits above it, and only the pill takes touches
        assertEquals(1, touch.size)
        assertTrue(touch[0].contains(rects[3].centerX(), rects[3].centerY()) && content < touch[0].top && content > touch[0].top - 10 * d)
        assertTrue(touch[0].bottom <= dock.height && rects[3].bottom > dock.height - 60 * d, "at the bottom")
        assertFalse(dock.testHas(DockView.Act.SPACE_ALT) || dock.testHas(DockView.Act.BACKSPACE), "just the one own key")
        assertTrue(abs((rects[0].left + rects.last().right) / 2 - dock.width / 2f) < 8 * d, "in the middle")
        tap(DockView.Act.ENTER)
        assertEquals<List<Any>>(listOf(Bar.Key.DELETE), keys, "the own key starts as Backspace")
        // dictating works the same, inside the pill
        tap(DockView.Act.MIC)
        relayout()
        assertTrue(dock.testTalking)
        assertTrue(dock.testHas(DockView.Act.ENTER) && dock.testHas(DockView.Act.CURSOR))
        assertFalse(dock.testHas(DockView.Act.MORE), "☰ gives way to Cursor and ABC")
    }

    @Test fun collapsingFromTheMenuLeavesTheRecordPillAndItsMenuOpensTheBarAgain() {
        floating()
        menu(DockView.MenuItem.COLLAPSE)
        assertTrue(dock.testCollapsed)
        assertFalse(dock.testMenu)
        assertTrue(Prefs.get(activity).getBoolean(Prefs.BAR_COLLAPSED, false), "remembered")
        for (a in listOf(DockView.Act.CURSOR, DockView.Act.KEYBOARD, DockView.Act.ENTER)) assertFalse(dock.testHas(a), "$a is gone")
        val pill = assertNotNull(dock.testCollapsedPill())
        assertEquals(52 * d, pill.height(), 1f, "the bar's height")
        assertTrue(pill.width() < 170 * d, "just the grip, ☰ and Voice: ${pill.width() / d} dp")
        assertEquals(activity.resources.displayMetrics.heightPixels, dock.height, "the whole screen, see-through, so it can go anywhere")
        assertTrue(pill.contains(at(DockView.Act.MIC).x, at(DockView.Act.MIC).y) && pill.contains(at(DockView.Act.MORE).x, at(DockView.Act.MORE).y))
        assertTrue(dock.testHas(DockView.Act.GRIP))
        tap(DockView.Act.MORE); relayout()
        assertTrue(dock.testMenu)
        assertEquals(DockView.MenuItem.EXPAND, dock.testMenuItems().first { it == DockView.MenuItem.EXPAND })
        menu(DockView.MenuItem.EXPAND)
        assertFalse(dock.testCollapsed)
        assertTrue(dock.testHas(DockView.Act.ENTER) && dock.testHas(DockView.Act.MORE))
    }

    @Test fun theOpenFloatingPillDragsByItsGripAndParksAtTheBottomAgain() {
        floating()
        val grip = at(DockView.Act.GRIP)
        val before = assertNotNull(dock.testItem(DockView.Act.MIC))
        touch(MotionEvent.ACTION_DOWN, grip)
        touch(MotionEvent.ACTION_MOVE, PointF(grip.x + 10 * d, grip.y - 300 * d))
        touch(MotionEvent.ACTION_MOVE, PointF(grip.x + 20 * d, grip.y - 500 * d))
        touch(MotionEvent.ACTION_UP, PointF(grip.x + 20 * d, grip.y - 500 * d)); idle(20)
        relayout()
        val after = assertNotNull(dock.testItem(DockView.Act.MIC))
        assertEquals(before.centerY() - 500 * d, after.centerY(), 3 * d, "moved up with the finger")
        assertEquals(before.centerX() + 20 * d, after.centerX(), 3 * d, "sideways too, as far as the screen allows")
        assertFalse(Prefs.get(activity).getBoolean(Prefs.FLOAT_PARKED, true), "floating over the app now")
        val (content, touch) = assertNotNull(dock.floatingInsets())
        assertEquals(dock.height, content, "the app keeps the whole screen")
        assertTrue(touch.single().contains(after.centerX(), after.centerY()))
        assertEquals(emptyList(), talk, "a drag isn't a tap")
        // the keys still work up there
        tap(DockView.Act.MIC)
        assertEquals(listOf("start"), talk)
        tap(DockView.Act.MIC); idle(600); relayout()
        // dropped near the bottom: parked again
        val g2 = at(DockView.Act.GRIP)
        touch(MotionEvent.ACTION_DOWN, g2)
        touch(MotionEvent.ACTION_MOVE, PointF(g2.x, g2.y + 300 * d))
        touch(MotionEvent.ACTION_MOVE, PointF(g2.x, g2.y + 480 * d))
        touch(MotionEvent.ACTION_UP, PointF(g2.x, g2.y + 480 * d)); idle(20)
        relayout()
        assertTrue(Prefs.get(activity).getBoolean(Prefs.FLOAT_PARKED, false))
        val (c2, t2) = assertNotNull(dock.floatingInsets())
        assertTrue(c2 < t2.single().top, "the app above it again")
        // a tap on a key isn't a drag
        tap(DockView.Act.ENTER)
        assertEquals<List<Any>>(listOf(Bar.Key.DELETE), keys)
    }

    @Test fun floatingAMessageIsATwoLineCardAboveThePillWhichKeepsItsKeys() {
        floating()
        val pill = assertNotNull(dock.testItem(DockView.Act.MIC))
        dock.showMessage("Not cleaned up (Claude's reply was far longer than what you said), typed as spoken")
        relayout()
        val card = assertNotNull(dock.testNotice(), "a card of its own")
        assertTrue(card.height() >= 48 * d - 0.5f, "a card, taller than the pill's keys")
        assertTrue(card.bottom <= pill.top, "above the pill")
        assertTrue(card.left >= 0 && card.right <= dock.width, "on screen")
        assertEquals(pill, dock.testItem(DockView.Act.MIC), "Voice stays a key, where it was")
        assertTrue(dock.testHas(DockView.Act.CURSOR) && dock.testHas(DockView.Act.KEYBOARD), "and the other keys stay")
        assertTrue(dock.floatingInsets()!!.second.any { it.contains(card.centerX(), card.centerY()) }, "the card takes touches")
        dock.hideVoice(); relayout()
        assertNull(dock.testNotice())
    }

    @Test fun floatingTappingTheCardDoesWhatItOffersAndVoiceStillListens() {
        floating()
        var opened = 0
        dock.showMessage("Way back from Gboard is off") { opened++ }
        relayout()
        val c = assertNotNull(dock.testNotice())
        val p = PointF(c.centerX(), c.centerY())
        touch(MotionEvent.ACTION_DOWN, p); touch(MotionEvent.ACTION_UP, p); idle(20)
        assertEquals(1, opened)
        assertEquals(Bar.Voice.OFF, dock.voice)
        dock.showMessage("Way back from Gboard is off") { opened++ }
        relayout()
        tap(DockView.Act.MIC)
        assertEquals(1, opened, "Voice doesn't run the card's action")
        assertEquals(listOf("start"), talk, "it listens")
    }

    @Test fun collapsedAMessageLeavesThePillSmallWithItsCardBesideIt() {
        floating(collapsed = true)
        val small = assertNotNull(dock.testCollapsedPill())
        dock.showMessage("Couldn't fix it: claude-haiku-5-5")
        relayout()
        assertEquals(small, dock.testCollapsedPill(), "the pill doesn't grow")
        val card = assertNotNull(dock.testNotice())
        assertFalse(RectF.intersects(card, small), "clear of the pill")
    }

    @Test fun dockedAMessageStaysInTheVoicePill() {
        dock.showMessage("Add an ElevenLabs key")
        relayout()
        assertNull(dock.testNotice())
    }

    private fun upright() {
        floating()
        menu(DockView.MenuItem.UPRIGHT)
        relayout()
    }

    @Test fun turnedUprightItsAColumnAgainstAnEdgeOverTheApp() {
        assertFalse(DockView.MenuItem.UPRIGHT in dock.testMenuItems().also { tap(DockView.Act.MORE); relayout() }.let { dock.testMenuItems() }, "not on the docked bar")
        tap(DockView.Act.MORE); relayout()
        upright()
        assertTrue(dock.testUpright)
        assertTrue(Prefs.get(activity).getBoolean(Prefs.BAR_UPRIGHT, false), "remembered")
        val order = listOf(DockView.Act.GRIP, DockView.Act.MORE, DockView.Act.CURSOR, DockView.Act.KEYBOARD, DockView.Act.MIC, DockView.Act.ENTER)
        val rects = order.map { assertNotNull(dock.testItem(it), "$it") }
        rects.zipWithNext().forEach { (a, b) -> assertTrue(a.bottom < b.top && abs(a.centerX() - b.centerX()) < 1f, "stacked: ⠿ ☰ Cursor ABC Voice own key") }
        rects.drop(1).forEach { assertEquals(it.width(), it.height(), 0.5f, "round keys") }
        assertTrue(rects[1].right > dock.width - 70 * d, "against the right edge")
        val (content, touch) = assertNotNull(dock.floatingInsets())
        assertEquals(dock.height, content, "the app keeps the whole screen")
        assertTrue(touch.first().width() < 70 * d, "only the column takes touches")
        tap(DockView.Act.MORE); relayout()
        assertTrue(DockView.MenuItem.SIDEWAYS in dock.testMenuItems())
        val paste = assertNotNull(dock.testMenuAt(DockView.MenuItem.PASTE))
        assertTrue(paste.x < rects[1].left, "the menu opens beside it, toward the middle")
        menu(DockView.MenuItem.SIDEWAYS)
        assertFalse(dock.testUpright)
        assertTrue(dock.testHas(DockView.Act.GRIP) && dock.testItem(DockView.Act.MORE)!!.width() > 0f)
    }

    @Test fun uprightTheRecordingMicStretchesUpToSendAndDownToCancel() {
        upright()
        tap(DockView.Act.MIC)
        relayout()
        assertTrue(dock.testTalking)
        val mic = at(DockView.Act.MIC)
        assertEquals(dock.testItem(DockView.Act.MIC)!!.width(), dock.testItem(DockView.Act.MIC)!!.height(), 0.5f, "still round: no wide pill")
        // a short pull springs back
        touch(MotionEvent.ACTION_DOWN, mic)
        touch(MotionEvent.ACTION_MOVE, PointF(mic.x, mic.y - 25 * d))
        touch(MotionEvent.ACTION_UP, PointF(mic.x, mic.y - 25 * d)); idle(20)
        assertTrue(dock.testTalking, "short of full stretch: nothing")
        // up to full stretch: sent
        touch(MotionEvent.ACTION_DOWN, mic)
        touch(MotionEvent.ACTION_MOVE, PointF(mic.x, mic.y - 30 * d))
        touch(MotionEvent.ACTION_MOVE, PointF(mic.x, mic.y - 70 * d)); idle(SWIPE_HOLD_MS + 50)
        touch(MotionEvent.ACTION_UP, PointF(mic.x, mic.y - 70 * d)); idle(20)
        assertEquals(listOf("start", "polish", "send"), talk)
        // down to full stretch: thrown away
        dock.hideVoice(); idle(600); relayout()
        tap(DockView.Act.MIC); relayout()
        val m2 = at(DockView.Act.MIC)
        touch(MotionEvent.ACTION_DOWN, m2)
        touch(MotionEvent.ACTION_MOVE, PointF(m2.x, m2.y + 30 * d))
        touch(MotionEvent.ACTION_MOVE, PointF(m2.x, m2.y + 70 * d)); idle(SWIPE_HOLD_MS + 50)
        touch(MotionEvent.ACTION_UP, PointF(m2.x, m2.y + 70 * d)); idle(20)
        assertEquals("cancel", talk.last())
        // a tap finishes and cleans up
        dock.hideVoice(); idle(600); relayout()
        tap(DockView.Act.MIC); relayout()
        tap(DockView.Act.MIC)
        assertEquals("polish", talk.last())
    }

    @Test fun uprightDroppedNearAnEdgeItSnapsAgainstIt() {
        upright()
        val grip = at(DockView.Act.GRIP)
        touch(MotionEvent.ACTION_DOWN, grip)
        touch(MotionEvent.ACTION_MOVE, PointF(grip.x - 120 * d, grip.y - 100 * d))
        touch(MotionEvent.ACTION_MOVE, PointF(grip.x - 320 * d, grip.y - 200 * d))
        touch(MotionEvent.ACTION_UP, PointF(grip.x - 320 * d, grip.y - 200 * d)); idle(20)
        relayout()
        assertTrue(dock.testItem(DockView.Act.MORE)!!.left < 70 * d, "against the left edge now")
        assertEquals(0f, Prefs.get(activity).getFloat(Prefs.FLOAT_X, 0.5f))
        assertEquals(grip.y - 200 * d, at(DockView.Act.GRIP).y, 3 * d, "where it was dropped, up and down")
    }

    @Test fun uprightItStaysWhereItsDroppedAwayFromTheEdges() {
        upright()
        val grip = at(DockView.Act.GRIP)
        // to the middle of the screen: it stays there
        val mid = dock.width / 2f
        touch(MotionEvent.ACTION_DOWN, grip)
        touch(MotionEvent.ACTION_MOVE, PointF((grip.x + mid) / 2, grip.y - 100 * d))
        touch(MotionEvent.ACTION_MOVE, PointF(mid, grip.y - 200 * d))
        touch(MotionEvent.ACTION_UP, PointF(mid, grip.y - 200 * d)); idle(20)
        relayout()
        assertEquals(mid, at(DockView.Act.GRIP).x, 3 * d, "left in the middle, not pushed to an edge")
        // nudged to within the snap distance of the right edge: it snaps against it
        val g2 = at(DockView.Act.GRIP)
        val nearRight = dock.width - 8 * d - 28 * d - 30 * d
        touch(MotionEvent.ACTION_DOWN, g2)
        touch(MotionEvent.ACTION_MOVE, PointF((g2.x + nearRight) / 2, g2.y))
        touch(MotionEvent.ACTION_MOVE, PointF(nearRight, g2.y))
        touch(MotionEvent.ACTION_UP, PointF(nearRight, g2.y)); idle(20)
        relayout()
        assertEquals(1f, Prefs.get(activity).getFloat(Prefs.FLOAT_X, 0.5f))
        assertTrue(dock.testItem(DockView.Act.MORE)!!.right > dock.width - 16 * d, "against the right edge")
    }

    @Test fun theCollapsedPillDragsAnywhereStaysOnScreenAndIsRemembered() {
        floating(collapsed = true)
        val before = assertNotNull(dock.testCollapsedPill())
        val from = at(DockView.Act.MIC)
        touch(MotionEvent.ACTION_DOWN, from)
        touch(MotionEvent.ACTION_MOVE, PointF(from.x - 100 * d, from.y - 300 * d))
        touch(MotionEvent.ACTION_MOVE, PointF(from.x - 200 * d, from.y - 400 * d))
        touch(MotionEvent.ACTION_UP, PointF(from.x - 200 * d, from.y - 400 * d)); idle(20)
        relayout()
        val after = assertNotNull(dock.testCollapsedPill())
        assertEquals(before.centerX() - 200 * d, after.centerX(), 2 * d)
        assertEquals(before.centerY() - 400 * d, after.centerY(), 2 * d)
        assertEquals(emptyList(), talk, "a drag isn't a tap: no dictation")
        // flung past the edge: kept on screen
        val p2 = at(DockView.Act.MIC)
        touch(MotionEvent.ACTION_DOWN, p2)
        touch(MotionEvent.ACTION_MOVE, PointF(p2.x + 2000 * d, p2.y + 3000 * d))
        touch(MotionEvent.ACTION_UP, PointF(p2.x + 2000 * d, p2.y + 3000 * d)); idle(20)
        relayout()
        val edge = assertNotNull(dock.testCollapsedPill())
        assertTrue(edge.right <= dock.width && edge.bottom <= dock.height && edge.left >= 0 && edge.top >= 0, "on screen: $edge")
        // and it comes back where it was left
        val again = DockView(activity, null)
        activity.setContentView(again, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        again.testSetBottomInset(0) // as the test's own view
        again.reloadSettings()
        idle(50)
        again.measure(View.MeasureSpec.makeMeasureSpec(dock.width, View.MeasureSpec.EXACTLY), 0)
        again.layout(0, 0, dock.width, again.measuredHeight)
        val back = assertNotNull(again.testCollapsedPill())
        assertEquals(edge.centerX(), back.centerX(), 2 * d)
        assertEquals(edge.centerY(), back.centerY(), 2 * d)
    }

    @Test fun recordingCollapsedGrowsThePillAndShrinksItBack() {
        floating(collapsed = true)
        val small = assertNotNull(dock.testCollapsedPill())
        tap(DockView.Act.MIC)
        relayout()
        assertEquals(listOf("start"), talk)
        val wide = assertNotNull(dock.testCollapsedPill())
        assertTrue(wide.width() > small.width() * 2, "the recording pill: ${wide.width() / d} dp")
        assertTrue(wide.left >= 0 && wide.right <= dock.width, "on screen")
        assertEquals(small.centerY(), wide.centerY(), 1f, "in place")
        assertFalse(dock.testHas(DockView.Act.MORE), "no ☰ while recording")
        tap(DockView.Act.MIC)
        idle(600)
        relayout()
        assertEquals(listOf("start", "polish"), talk)
        assertTrue(dock.testCollapsed)
    }

    @Test fun neverSitsUnderTheNavigationBarEvenWhenInsetsReadZero() {
        val fresh = DockView(activity, null)
        activity.setContentView(fresh, android.view.ViewGroup.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT))
        idle(50)
        fresh.measure(View.MeasureSpec.makeMeasureSpec((400 * d).toInt(), View.MeasureSpec.EXACTLY), 0)
        val id = activity.resources.getIdentifier("navigation_bar_height", "dimen", "android")
        val floor = activity.resources.getDimensionPixelSize(id)
        assertTrue(floor > 0)
        assertTrue(fresh.measuredHeight >= (52 * d).toInt() + floor, "bar lifted above the system navigation: ${fresh.measuredHeight}")
    }

    @Test fun tappingTheVoicePillFinishesAndPolishes() {
        tap(DockView.Act.MIC)
        assertEquals(listOf("start"), talk)
        assertTrue(dock.testTalking)
        assertFalse(dock.testHas(DockView.Act.FINISH), "no ✓: the pill itself finishes")
        assertTrue(dock.testHas(DockView.Act.CURSOR) && dock.testHas(DockView.Act.KEYBOARD), "Cursor and ABC stay to hand")
        assertFalse(dock.testHas(DockView.Act.MORE), "⋮ is pushed off the bar")
        tap(DockView.Act.MIC)
        assertEquals(listOf("start", "polish"), talk)
        tap(DockView.Act.MIC)
        swipe(-(dock.testSwipeMark() + 10f))
        assertEquals(listOf("start", "polish", "start", "cancel"), talk)
    }

    @Test fun aPauseCleansUpHalfwayAndTheSilenceTimeoutStillEnds() {
        tap(DockView.Act.MIC)            // the default timeout is 10 s: cleanup at 5 s, finish at 10 s
        idle(4_800)
        assertEquals(listOf("start"), talk)
        idle(400)
        assertEquals(listOf("start", "quiet"), talk)
        dock.heardSpeech()               // talking again: a new quiet stretch, a new cleanup
        idle(5_200)
        assertEquals(listOf("start", "quiet", "quiet"), talk)
        idle(5_000)
        assertEquals(listOf("start", "quiet", "quiet", "end"), talk)
    }

    @Test fun whileTalkingCursorAndAbcShrinkToTheLeftAndPushMoreOff() {
        dock.canPaste = true
        dock.clipPreview = "Meet at the trailhead"
        relayout()
        val more = dock.testItem(DockView.Act.MORE)!!
        val bksp = dock.testItem(DockView.Act.BACKSPACE)!!
        val voice = dock.testItem(DockView.Act.MIC)!!
        tap(DockView.Act.MIC)
        relayout()
        assertFalse(dock.testHas(DockView.Act.MORE), "⋮ is pushed off the bar")
        assertEquals(more, dock.testItem(DockView.Act.CURSOR), "Cursor takes ⋮'s place, as an icon")
        val abc = dock.testItem(DockView.Act.KEYBOARD)!!
        assertEquals(more.width(), abc.width(), 1f)
        assertEquals(bksp, dock.testItem(DockView.Act.PAUSE), "⏸ in ⌫'s place, right of the pill")
        val pill = dock.testItem(DockView.Act.MIC)!!
        assertTrue(pill.left > abc.right); assertEquals(voice.right, pill.right, 1f)
        assertFalse(dock.testHas(DockView.Act.TALK_PASTE) || dock.testHas(DockView.Act.DISCARD))
    }

    @Test fun withSevenButtonsCursorAndAbcTakeTheFirstTwoPlacesWhileDictating() {
        Prefs.get(activity).edit().commit()
        dock.reloadSettings()
        relayout()
        val more = dock.testItem(DockView.Act.MORE)!!
        val own = dock.testItem(DockView.Act.SPACE_ALT)!!
        val voice = dock.testItem(DockView.Act.MIC)!!
        val bksp = dock.testItem(DockView.Act.BACKSPACE)!!
        val enter = dock.testItem(DockView.Act.ENTER)!!
        tap(DockView.Act.MIC)
        relayout()
        assertEquals(more, dock.testItem(DockView.Act.CURSOR), "Cursor slides into ⋮'s place")
        assertEquals(own, dock.testItem(DockView.Act.KEYBOARD), "ABC into the own key's")
        assertFalse(dock.testHas(DockView.Act.MORE) || dock.testHas(DockView.Act.SPACE_ALT), "those are pushed off the bar")
        val pill = dock.testItem(DockView.Act.MIC)!!
        assertEquals(own.right + 5 * d, pill.left, 1f); assertEquals(voice.right, pill.right, 1f)
        assertEquals(bksp, dock.testItem(DockView.Act.PAUSE), "⏸ takes the place right of the pill")
        assertEquals(enter, dock.testItem(DockView.Act.BACKSPACE), "⌫ moves into ↵'s place")
        assertFalse(dock.testHas(DockView.Act.ENTER), "↵ slides off the right edge")
        tap(DockView.Act.BACKSPACE)
        assertEquals<List<Any>>(listOf(Bar.Key.DELETE), keys)
        assertTrue(dock.testTalking, "keys don't end the dictation")
        // finished: everything back where it was
        tap(DockView.Act.MIC)
        relayout()
        assertEquals(bksp, dock.testItem(DockView.Act.BACKSPACE))
        assertEquals(enter, dock.testItem(DockView.Act.ENTER))
        assertFalse(dock.testHas(DockView.Act.PAUSE), "no ⏸ when not dictating")
    }

    @Test fun pauseStopsListeningWithoutEndingTheDictationAndPlayPicksItUpAgain() {
        tap(DockView.Act.MIC)
        relayout()
        tap(DockView.Act.PAUSE)
        assertTrue(dock.testHeld, "paused")
        assertTrue(dock.testTalking, "still the same dictation")
        assertEquals(listOf("start", "hold"), talk)
        // the silence countdown waits while paused: a long quiet doesn't finish it
        idle(30_000)
        assertTrue(dock.testTalking && dock.testHeld, "not finished by the quiet")
        assertFalse("end" in talk || "quiet" in talk)
        tap(DockView.Act.PAUSE)
        assertFalse(dock.testHeld)
        assertTrue(dock.testTalking)
        assertEquals(listOf("start", "hold", "go on"), talk)
        // and finishing ends the pause with it
        tap(DockView.Act.PAUSE)
        tap(DockView.Act.MIC)
        assertFalse(dock.testTalking || dock.testHeld)
    }

    @Test fun theFloatingPillKeepsItsOwnKeyWhileDictating() {
        floating()
        tap(DockView.Act.MIC)
        relayout()
        assertFalse(dock.testHas(DockView.Act.PAUSE), "no room for ⏸ in the pill")
        assertTrue(dock.testHas(DockView.Act.ENTER))
    }

    @Test fun anOwnKeySetToFixListensForWhatToFix() {
        sevenButtons("fix_last")
        // no dictation needed: the service fixes whatever's in the box (and says so when there's nothing)
        tap(DockView.Act.SPACE_ALT)
        relayout()
        assertEquals(listOf("fix"), talk)
        assertTrue(dock.testTalking && dock.testFixMode)
        // a swipe right finishes it, but there's nothing to send
        val pill = at(DockView.Act.MIC)
        touch(MotionEvent.ACTION_DOWN, pill)
        touch(MotionEvent.ACTION_MOVE, PointF(pill.x + dock.testSwipeMark() + 20 * d, pill.y))
        touch(MotionEvent.ACTION_UP, PointF(pill.x + dock.testSwipeMark() + 20 * d, pill.y)); idle(20)
        assertEquals(listOf("fix", "polish"), talk)
        assertFalse(dock.testFixMode)
    }

    @Test fun holdingVoiceIsPushToTalkAndLettingGoSends() {
        val v = at(DockView.Act.MIC)
        touch(MotionEvent.ACTION_DOWN, v); idle(300)
        assertEquals(emptyList(), talk, "not yet: a press is still a press")
        idle(200)
        assertEquals(listOf("start"), talk, "held: listening")
        assertFalse(dock.testFixMode)
        assertTrue(dock.testTalking)
        touch(MotionEvent.ACTION_UP, v); idle(20)
        assertEquals(listOf("start", "polish", "send"), talk, "let go: polished and sent, like a swipe right")
        assertFalse(dock.testTalking)
        // a plain tap still dictates, and doesn't send
        dock.reset()
        talk.clear()
        relayout()
        tap(DockView.Act.MIC)
        assertEquals(listOf("start"), talk)
    }

    @Test fun pushToTalkDoesNotSlideThePill() {
        val v = at(DockView.Act.MIC)
        touch(MotionEvent.ACTION_DOWN, v); idle(500)
        relayout()
        val p = at(DockView.Act.MIC)
        val to = PointF(p.x - dock.testSwipeMark() - 20 * d, p.y)
        touch(MotionEvent.ACTION_MOVE, to); idle(SWIPE_HOLD_MS + 50)
        assertTrue(dock.testTalking, "a wandering finger doesn't cancel")
        touch(MotionEvent.ACTION_UP, to); idle(20)
        assertEquals(listOf("start", "polish", "send"), talk, "letting go still sends")
    }

    @Test fun theScreenStaysOnWhileListening() {
        assertFalse(dock.keepScreenOn)
        tap(DockView.Act.MIC)
        assertTrue(dock.keepScreenOn, "a long dictation isn't cut off by the screen sleeping")
        relayout()
        tap(DockView.Act.MIC)
        assertFalse(dock.keepScreenOn)
    }

    @Test fun thePillSaysConnectingUntilTheRecognizerIsReadyOrWordsArrive() {
        tap(DockView.Act.MIC)
        dock.showListening()
        assertTrue(dock.testConnecting)
        dock.showReady()
        assertFalse(dock.testConnecting)
        // no ready signal, but words came back: it's hearing
        dock.showListening()
        assertTrue(dock.testConnecting)
        dock.heardSpeech()
        assertFalse(dock.testConnecting)
    }

    @Test fun theKeyboardInTheFirstFourSecondsDropsWhatWasHeard() {
        tap(DockView.Act.MIC)
        relayout()
        idle(1_000)
        tap(DockView.Act.KEYBOARD)
        relayout()
        // thrown away (no cleanup, nothing kept), and the keyboard is up with nothing to come back to
        assertEquals(listOf("start", "cancel", "keys open"), talk)
        assertFalse(dock.testTalking)
        assertEquals(DockView.Drawer.KEYS, dock.drawer)
        pullKeysDown()
        relayout()
        assertFalse(dock.testTalking, "no listening to resume")
        // the same for Gboard (a hold, with this setting)
        tap(DockView.Act.MIC)
        relayout()
        touch(MotionEvent.ACTION_DOWN, at(DockView.Act.KEYBOARD)); idle(500); touch(MotionEvent.ACTION_UP, at(DockView.Act.KEYBOARD)); idle(20)
        assertEquals(listOf("start", "cancel", "keys open", "keys closed", "start", "cancel"), talk)
        assertEquals(1, toGboard)
    }

    @Test fun pausingForTheKeyboardKeepsThePolishingPillAndBarOutOfItsWay() {
        tap(DockView.Act.MIC)
        relayout()
        idle(4_100) // past the first moments, so it's a pause
        tap(DockView.Act.KEYBOARD)
        dock.showCleaning("raw words") // the service polishing what was said
        relayout()
        assertEquals(DockView.Drawer.KEYS, dock.drawer)
        assertEquals(Bar.Voice.CLEANING, dock.voice, "what was said is still being polished")
        for (a in listOf(DockView.Act.MIC, DockView.Act.CURSOR, DockView.Act.KEYBOARD, DockView.Act.BACKSPACE, DockView.Act.MORE))
            assertFalse(dock.testHas(a), "$a gives way to the keyboard")
    }

    @Test fun cursorOrAbcPausesTheDictationAndClosingThemListensAgain() {
        tap(DockView.Act.MIC)
        relayout()
        tap(DockView.Act.CURSOR)
        relayout()
        assertEquals(listOf("start", "polish"), talk, "what was said is finished, to work on")
        assertEquals(DockView.Drawer.PAD, dock.drawer)
        assertFalse(dock.testTalking)
        // Done on the pad: listening again
        tap(DockView.Act.CURSOR)
        relayout()
        assertEquals(DockView.Drawer.NONE, dock.drawer)
        assertEquals(listOf("start", "polish", "start"), talk)
        assertTrue(dock.testTalking)
        // ABC: the keyboard; a trip to its menu and back keeps the pause, and pulling it down brings listening back
        idle(4_100)
        tap(DockView.Act.KEYBOARD)
        relayout()
        assertEquals(DockView.Drawer.KEYS, dock.drawer)
        val menu = keysMenuKey()
        touch(MotionEvent.ACTION_DOWN, menu); touch(MotionEvent.ACTION_UP, menu); idle(20)
        relayout()
        assertTrue(dock.testMenu)
        menu(DockView.MenuItem.DICTATIONS)
        assertEquals(DockView.Drawer.KEYS, dock.drawer, "the dictations open in the menu, over the keyboard")
        assertFalse(dock.testTalking)
        touch(MotionEvent.ACTION_DOWN, PointF(dock.width - 4f, 2f)); touch(MotionEvent.ACTION_UP, PointF(dock.width - 4f, 2f)); idle(20)
        relayout()
        assertFalse(dock.testMenu)
        assertEquals(DockView.Drawer.KEYS, dock.drawer)
        assertFalse(dock.testTalking)
        pullKeysDown()
        relayout()
        assertTrue(dock.testTalking)
        assertEquals(listOf("start", "polish", "start", "polish", "keys open", "keys closed", "start"), talk, "the menu over the keyboard leaves it up")
        // paused for the keyboard, then off to Gboard: no listening to come back to
        idle(4_100)
        tap(DockView.Act.KEYBOARD)
        relayout()
        val vb2 = keysMenuKey()
        touch(MotionEvent.ACTION_DOWN, vb2); idle(500); touch(MotionEvent.ACTION_UP, vb2); idle(200)
        relayout()
        assertEquals(1, toGboard)
        assertFalse(dock.testTalking)
    }

    @Test fun theSevenButtonBarsOwnKeyDoesWhatItsSetToAndReturnAndDeleteStayPut() {
        Prefs.get(activity).edit().commit()
        dock.reloadSettings()
        relayout()
        val enter = dock.testItem(DockView.Act.ENTER)!!
        val bksp = dock.testItem(DockView.Act.BACKSPACE)!!
        for (key in Bar.ExtraKey.entries) {
            Prefs.get(activity).edit().putString(Prefs.BAR_KEY, key.pref).commit()
            dock.reloadSettings()
            relayout()
            assertEquals(enter, dock.testItem(DockView.Act.ENTER), "↵ stays at the right end with $key")
            assertEquals(bksp, dock.testItem(DockView.Act.BACKSPACE), "⌫ stays next to it with $key")
            tap(DockView.Act.SPACE_ALT)
            if (key == Bar.ExtraKey.FIX_LAST) dock.reset() // it listens for what to fix: back to rest for the next one
            if (key == Bar.ExtraKey.PUNCTUATION) { assertTrue(dock.testMarks, "the palette"); relayout(); tap(DockView.Act.SPACE_ALT); assertFalse(dock.testMarks) }
        }
        assertEquals<List<Any>>(listOf(Bar.Key.SPACE, Bar.Key.DELETE, Bar.Key.ENTER, Bar.Key.UNDO), keys)
        assertEquals(listOf(Bar.EditAction.PASTE, Bar.EditAction.SELECT_ALL), edits)
        assertEquals(listOf("repeat"), dictationActions)
    }

    @Test fun theMenuKeyIsAlwaysTheMenuAndTheOtherThreeAreOwnKeys() {
        sevenButtons()
        // ☰ opens the list and closes it; a hold doesn't offer choices
        tap(DockView.Act.MORE)
        assertTrue(dock.testMenu)
        relayout()
        tap(DockView.Act.MORE)
        assertFalse(dock.testMenu)
        val more = at(DockView.Act.MORE)
        touch(MotionEvent.ACTION_DOWN, more); idle(400)
        assertFalse(dock.testPicker, "☰ isn't an own key")
        touch(MotionEvent.ACTION_UP, more); idle(20)
        if (dock.testMenu) { tap(DockView.Act.MORE) }
        relayout()
        tap(DockView.Act.ENTER)
        assertEquals<List<Any>>(listOf(Bar.Key.ENTER), keys)
        // Flick up from ↵ and pick Undo. Its choices line up with its right edge.
        val ret = at(DockView.Act.ENTER)
        flickUpFrom(DockView.Act.ENTER)
        val undo = assertNotNull(dock.testPickerRow(Bar.ExtraKey.UNDO))
        assertTrue(undo.x <= ret.x + 1, "the column ends at the key's right edge")
        touch(MotionEvent.ACTION_DOWN, undo); touch(MotionEvent.ACTION_UP, undo); idle(20)
        assertEquals("undo", Prefs.get(activity).getString(Prefs.BAR_KEY_ENTER, null))
        relayout()
        tap(DockView.Act.ENTER)
        assertEquals(Bar.Key.UNDO, keys.last())
    }

    @Test fun theMenuSwitchesStyleAndAnOldStyleKeyIsItsSlotsKeyAgain() {
        // Docked ↔ floating is no longer an own key: one saved as it is the slot's own key again
        Prefs.get(activity).edit().putString(Prefs.BAR_KEY_ENTER, "style").commit()
        dock.reloadSettings()
        relayout()
        tap(DockView.Act.ENTER)
        assertEquals<List<Any>>(listOf(Bar.Key.ENTER), keys)
        assertEquals(Prefs.BAR_STYLE_DOCKED, Prefs.get(activity).getString(Prefs.BAR_STYLE, Prefs.BAR_STYLE_DOCKED))
        menu(DockView.MenuItem.FLOAT)
        assertEquals(Prefs.BAR_STYLE_FLOATING, Prefs.get(activity).getString(Prefs.BAR_STYLE, null))
        menu(DockView.MenuItem.DOCK)
        assertEquals(Prefs.BAR_STYLE_DOCKED, Prefs.get(activity).getString(Prefs.BAR_STYLE, null))
    }

    private fun punctuationKey() {
        Prefs.get(activity).edit().putString(Prefs.BAR_KEY_ENTER, "punctuation").putString(Prefs.BAR_KEY_FLOAT, "punctuation").commit()
        dock.reloadSettings()
        relayout()
    }
    private fun mark(k: Any) {
        val p = assertNotNull(dock.testMarksAt(k), "$k is on the palette")
        touch(MotionEvent.ACTION_DOWN, p); touch(MotionEvent.ACTION_UP, p); idle(20)
    }

    @Test fun thePunctuationKeyOpensAPaletteThatStaysUpUntilATapAwayFromIt() {
        punctuationKey()
        tap(DockView.Act.ENTER)
        relayout()
        assertTrue(dock.testMarks)
        val box = assertNotNull(dock.testMarksBox)
        val key = assertNotNull(dock.testItem(DockView.Act.ENTER)).apply { offset(0f, dock.testBarTop) }
        assertTrue(box.bottom <= key.top, "above its key")
        assertTrue(box.right <= key.right + 1 && box.right >= key.right - 8 * d - 1, "lined up with the key's right edge, kept off the screen's")
        assertTrue(box.left >= 0f && box.top >= 0f, "on screen")
        assertEquals(activity.resources.displayMetrics.heightPixels, dock.measuredHeight, "the window covers the screen, to catch the tap away")
        assertTrue(dock.catchesEveryTouch())
        mark(DockView.MarkKey("?", false))
        mark(DockView.MarkKey(",", false))
        mark(DockView.MarkKey("@", true))
        assertEquals(listOf("?", ",", "@"), typed, "each mark typed, the recent row's too")
        assertTrue(dock.testMarks, "still up after each")
        mark(DockView.MarkBksp)
        mark(DockView.MarkSpace)
        mark(DockView.MarkEnter)
        assertEquals<List<Any>>(listOf(Bar.Key.DELETE, Bar.Key.SPACE, Bar.Key.ENTER), keys)
        // a tap away closes it, and does nothing else
        tap(DockView.Act.MIC)
        assertFalse(dock.testMarks)
        assertTrue(talk.isEmpty(), "Voice wasn't started by the tap that closed it")
        relayout()
        // and the key opens and closes it again
        tap(DockView.Act.ENTER); relayout()
        assertEquals(listOf("@", ",", "?", "!", "&", "#"), dock.testMarksRecent, "the recent row leads with what was just used")
        tap(DockView.Act.ENTER)
        assertFalse(dock.testMarks)
        assertFalse(dock.catchesEveryTouch())
        relayout()
        assertEquals((70 * d).toInt(), dock.height, "and the window is just the bar again")
    }

    @Test fun thePalettesPagesSwipeAcrossAndItsDotsJumpToOne() {
        punctuationKey()
        tap(DockView.Act.ENTER); relayout()
        assertEquals(0, dock.testMarksPage)
        val box = assertNotNull(dock.testMarksBox)
        val from = assertNotNull(dock.testMarksAt(DockView.MarkKey("!", false)))
        fun swipe(dx: Float) {
            touch(MotionEvent.ACTION_DOWN, from)
            for (i in 1..6) touch(MotionEvent.ACTION_MOVE, PointF(from.x + dx * i / 6, from.y))
            touch(MotionEvent.ACTION_UP, PointF(from.x + dx, from.y)); idle(20)
        }
        swipe(-box.width() / 2)
        assertEquals(1, dock.testMarksPage, "swiped left: the next page")
        assertTrue(typed.isEmpty(), "a swipe types nothing")
        swipe(-box.width() / 2)
        assertEquals(2, dock.testMarksPage)
        swipe(-box.width() / 2)
        assertEquals(2, dock.testMarksPage, "the last page goes no further")
        swipe(box.width() / 10)
        assertEquals(2, dock.testMarksPage, "a short drag springs back")
        mark(DockView.MarkDot(0))
        assertEquals(0, dock.testMarksPage)
        mark(DockView.MarkDot(1))
        mark(DockView.MarkKey("%", false))
        assertEquals(listOf("%"), typed)
    }

    @Test fun holdingADottedMarkOffersItsVariants() {
        punctuationKey()
        tap(DockView.Act.ENTER); relayout()
        mark(DockView.MarkDot(1))
        val dollar = assertNotNull(dock.testMarksAt(DockView.MarkKey("$", false)))
        touch(MotionEvent.ACTION_DOWN, dollar); idle(400)
        val pound = assertNotNull(dock.testVariantAt("£"), "€ £ ¥ ¢ above it")
        assertTrue(pound.y < dollar.y)
        touch(MotionEvent.ACTION_MOVE, pound); touch(MotionEvent.ACTION_UP, pound); idle(20)
        assertEquals(listOf("£"), typed)
        assertNull(dock.testVariantAt("£"), "the strip goes")
        assertTrue(dock.testMarks, "the palette stays")
        // a quick tap is just the mark; a mark with no variants does nothing more when held
        mark(DockView.MarkKey("$", false))
        val hash = assertNotNull(dock.testMarksAt(DockView.MarkKey("#", false)))
        touch(MotionEvent.ACTION_DOWN, hash); idle(400); touch(MotionEvent.ACTION_UP, hash); idle(20)
        assertEquals(listOf("£", "$", "#"), typed)
    }

    @Test fun floatingThePaletteRisesFromThePillAndUprightItSitsBesideTheColumn() {
        punctuationKey()
        floating()
        tap(DockView.Act.ENTER); relayout()
        val box = assertNotNull(dock.testMarksBox)
        val pill = assertNotNull(dock.testItem(DockView.Act.ENTER)).apply { offset(0f, dock.testBarTop) }
        assertTrue(box.bottom <= pill.top && box.top >= 0f, "above the parked pill, on screen")
        assertTrue(dock.floatingInsets()!!.second.any { it.contains(2f, 2f) }, "every touch, even far from it, so a tap away goes no further")
        tap(DockView.Act.ENTER)
        assertFalse(dock.testMarks)
        upright()
        tap(DockView.Act.ENTER); relayout()
        val col = assertNotNull(dock.testItem(DockView.Act.ENTER)).apply { offset(0f, dock.testBarTop) }
        val beside = assertNotNull(dock.testMarksBox)
        assertTrue(beside.right <= col.left, "beside the column, toward the middle")
    }

    @Test fun onlyTheSpaceKeySlidesTheCursor() {
        Prefs.get(activity).edit().putString(Prefs.BAR_KEY, "paste").commit()
        dock.reloadSettings()
        relayout()
        val p = at(DockView.Act.SPACE_ALT)
        touch(MotionEvent.ACTION_DOWN, p)
        touch(MotionEvent.ACTION_MOVE, PointF(p.x + 80 * d, p.y))
        touch(MotionEvent.ACTION_UP, PointF(p.x + 80 * d, p.y))
        idle(20)
        assertFalse(keys.contains(Bar.Key.RIGHT), "a slide on the paste key doesn't move the cursor")
    }

    private fun sevenButtons(key: String = "space") {
        Prefs.get(activity).edit().putString(Prefs.BAR_KEY, key).commit()
        dock.reloadSettings()
        relayout()
    }

    @Test fun holdingAnExtraKeyDoesNothingUnlessItIsBackspace() {
        sevenButtons()
        for (act in listOf(DockView.Act.SPACE_ALT, DockView.Act.ENTER)) {
            val key = at(act)
            touch(MotionEvent.ACTION_DOWN, key)
            idle(500)
            assertFalse(dock.testPicker)
            touch(MotionEvent.ACTION_UP, key)
            assertTrue(keys.isEmpty(), "release after a hold does not tap the key")
        }
        Prefs.get(activity).edit().putString(Prefs.BAR_KEY_FLOAT, "paste").commit()
        floating()
        val key = at(DockView.Act.ENTER)
        touch(MotionEvent.ACTION_DOWN, key); idle(500); touch(MotionEvent.ACTION_UP, key)
        assertFalse(dock.testPicker)
        assertTrue(edits.isEmpty())
        tap(DockView.Act.ENTER)
        assertEquals(listOf(Bar.EditAction.PASTE), edits, "a tap still uses the assigned action")
    }

    @Test fun aFlickUpOpensTheChoicesAtOnceAndLeavesThemUpForATap() {
        sevenButtons()
        val key = at(DockView.Act.SPACE_ALT)
        touch(MotionEvent.ACTION_DOWN, key)
        touch(MotionEvent.ACTION_MOVE, PointF(key.x, key.y - 40 * d))
        assertTrue(dock.testPicker)
        relayout()
        // the flick carries on over a choice and lets go there: nothing is chosen
        val undo = dock.testPickerRow(Bar.ExtraKey.UNDO)!!
        touch(MotionEvent.ACTION_MOVE, undo)
        touch(MotionEvent.ACTION_UP, undo)
        idle(20)
        assertTrue(dock.testPicker, "still up after the flick")
        assertEquals("space", Prefs.get(activity).getString(Prefs.BAR_KEY, null), "the lift chose nothing")
        touch(MotionEvent.ACTION_DOWN, undo); touch(MotionEvent.ACTION_UP, undo); idle(20)
        assertFalse(dock.testPicker)
        assertEquals("undo", Prefs.get(activity).getString(Prefs.BAR_KEY, null), "a tap chooses")
        assertTrue(keys.isEmpty(), "set, not run")
    }

    @Test fun aFlickUpOpensTheChoicesEvenWhenTheLiftCarriesMostOfIt() {
        sevenButtons()
        val key = at(DockView.Act.SPACE_ALT)
        // the last move is barely off the key; the lift is well above it
        touch(MotionEvent.ACTION_DOWN, key)
        touch(MotionEvent.ACTION_MOVE, PointF(key.x, key.y - 6 * d))
        touch(MotionEvent.ACTION_UP, PointF(key.x + 4 * d, key.y - 34 * d))
        idle(20)
        assertTrue(dock.testPicker, "the flick opened the choices")
        assertTrue(keys.isEmpty(), "and typed no space")
        relayout()
        val undo = dock.testPickerRow(Bar.ExtraKey.UNDO)!!
        touch(MotionEvent.ACTION_DOWN, undo); touch(MotionEvent.ACTION_UP, undo); idle(20)
        assertFalse(dock.testPicker)
        assertEquals("undo", Prefs.get(activity).getString(Prefs.BAR_KEY, null))
    }

    @Test fun aShortQuickFlickOpensTheChoicesButASlowDriftIsATap() {
        sevenButtons()
        val key = at(DockView.Act.SPACE_ALT)
        touch(MotionEvent.ACTION_DOWN, key)
        touch(MotionEvent.ACTION_UP, PointF(key.x, key.y - 14 * d))
        idle(20)
        assertTrue(dock.testPicker, "14 dp up at once is a flick")
        relayout()
        val enter = at(DockView.Act.ENTER)
        touch(MotionEvent.ACTION_DOWN, enter); touch(MotionEvent.ACTION_UP, enter); idle(20)
        assertFalse(dock.testPicker)
        // the same 14 dp, let go after a while: a tap that wandered, so it types its space
        relayout()
        val k2 = at(DockView.Act.SPACE_ALT)
        touch(MotionEvent.ACTION_DOWN, k2); idle(250)
        touch(MotionEvent.ACTION_UP, PointF(k2.x, k2.y - 14 * d))
        idle(20)
        assertFalse(dock.testPicker)
        assertTrue(keys.contains(Bar.Key.SPACE), "a slow drift is still a press")
    }

    @Test fun aTapOutsideTheExtraKeyChoicesClosesThemWithoutActivatingAnotherKey() {
        sevenButtons()
        flickUpFrom(DockView.Act.SPACE_ALT)
        assertTrue(dock.testPicker, "still up after letting go")
        assertTrue(keys.isEmpty())
        relayout()
        val last = dock.testPickerRow(Bar.ExtraKey.LAST_DICTATION)!!
        touch(MotionEvent.ACTION_DOWN, last); touch(MotionEvent.ACTION_UP, last); idle(20)
        assertFalse(dock.testPicker)
        assertEquals(emptyList(), dictationActions, "a tap on a choice sets it too, without running it")
        assertEquals("last_dictation", Prefs.get(activity).getString(Prefs.BAR_KEY, null))
        // open again, then tap the bar's ↵: closes, and ↵ isn't pressed
        relayout()
        flickUpFrom(DockView.Act.SPACE_ALT)
        val enter = at(DockView.Act.ENTER)
        touch(MotionEvent.ACTION_DOWN, enter); touch(MotionEvent.ACTION_UP, enter); idle(20)
        assertFalse(dock.testPicker)
        assertTrue(keys.isEmpty(), "the tap that closes it does nothing else")
    }

    @Test fun extraKeyChoicesCanBeDismissedFarAboveTheDockedOrFloatingBar() {
        for (floatingBar in listOf(false, true)) {
            if (floatingBar) floating()
            val act = if (floatingBar) DockView.Act.ENTER else DockView.Act.BACKSPACE
            flickUpFrom(act)
            assertTrue(dock.testPicker)
            assertTrue(dock.catchesEveryTouch())
            assertEquals(activity.resources.displayMetrics.heightPixels, dock.height)
            val away = PointF(dock.width - 2f, 2f)
            if (floatingBar) assertTrue(dock.floatingInsets()!!.second.any { it.contains(away.x, away.y) })
            touch(MotionEvent.ACTION_DOWN, away); touch(MotionEvent.ACTION_UP, away)
            relayout()
            assertFalse(dock.testPicker)
            assertFalse(dock.catchesEveryTouch())
            if (floatingBar) assertFalse(dock.floatingInsets()!!.second.any { it.contains(away.x, away.y) })
            assertTrue(keys.isEmpty())
        }
    }

    @Test fun tappingJustBesideAnExtraKeyChoiceDismissesWithoutSelectingIt() {
        flickUpFrom(DockView.Act.BACKSPACE)
        val undo = assertNotNull(dock.testPickerRow(Bar.ExtraKey.UNDO))
        val beside = PointF(undo.x - 115 * d, undo.y)
        touch(MotionEvent.ACTION_DOWN, beside); touch(MotionEvent.ACTION_UP, beside)
        assertFalse(dock.testPicker)
        assertNull(Prefs.get(activity).getString(Prefs.BAR_KEY_RIGHT, null))
    }

    @Test fun slidingTheSpaceKeySidewaysStillMovesTheCursorAndOpensNothing() {
        sevenButtons()
        val key = at(DockView.Act.SPACE_ALT)
        touch(MotionEvent.ACTION_DOWN, key)
        touch(MotionEvent.ACTION_MOVE, PointF(key.x + 60 * d, key.y))
        idle(500)
        touch(MotionEvent.ACTION_UP, PointF(key.x + 60 * d, key.y))
        idle(20)
        assertFalse(dock.testPicker)
        assertTrue(keys.contains(Bar.Key.RIGHT))
    }

    @Test fun noClipboardNoPasteButton() {
        dock.canPaste = false
        tap(DockView.Act.MIC)
        relayout()
        assertFalse(dock.testHas(DockView.Act.TALK_PASTE))
    }

    @Test fun theMenuIsAListWithEditKeysAndPasteFromTheClipboard() {
        tap(DockView.Act.MORE)
        relayout()
        assertTrue(dock.testMenu)
        assertEquals(DockView.Drawer.NONE, dock.drawer, "a list, not the old panel")
        assertEquals(listOf(DockView.MenuItem.PASTE, DockView.MenuItem.DICTATIONS, DockView.MenuItem.FLOAT, DockView.MenuItem.SWITCH, DockView.MenuItem.SETTINGS), dock.testMenuItems())
        // the edit keys leave it open; cut and copy want a selection
        menu(DockView.MenuEdit.COPY)
        assertEquals(emptyList(), edits, "nothing selected: nothing to copy")
        menu(DockView.MenuEdit.SELECT_ALL)
        dock.hasSelection = true
        menu(DockView.MenuEdit.COPY)
        menu(DockView.MenuEdit.UNDO)
        assertEquals(listOf(Bar.EditAction.SELECT_ALL, Bar.EditAction.COPY), edits)
        assertEquals<List<Any>>(listOf(Bar.Key.UNDO), keys)
        assertTrue(dock.testMenu, "still open")
        // Paste: whatever's on the clipboard, copied anywhere; then the list closes
        dock.canPaste = false
        menu(DockView.MenuItem.PASTE)
        assertEquals(2, edits.size, "nothing to paste")
        dock.canPaste = true
        dock.clipPreview = "Meet at the trailhead"
        menu(DockView.MenuItem.PASTE)
        assertEquals(Bar.EditAction.PASTE, edits.last())
        assertFalse(dock.testMenu)
        // a tap anywhere else closes it
        tap(DockView.Act.MORE); relayout()
        assertTrue(dock.testMenu)
        val far = PointF(dock.width - 4f, at(DockView.Act.MIC).y)
        touch(MotionEvent.ACTION_DOWN, far); touch(MotionEvent.ACTION_UP, far); idle(20)
        assertFalse(dock.testMenu)
        assertEquals(emptyList(), talk, "and that tap did nothing else")
    }

    @Test fun recentDictationsOpenInsideTheMenuAndATapPastesOneAsTyped() {
        dock.dictations = (1..7).map { DictationHistory.Entry(it.toLong(), "heard $it", "Typed $it.") }.reversed()
        menu(DockView.MenuItem.DICTATIONS)
        assertTrue(dock.testMenu, "the menu stays up: the same card, now the dictations")
        assertEquals(DockView.MenuPage.DICTATIONS, dock.testMenuPage)
        assertEquals(DockView.Drawer.NONE, dock.drawer, "no panel")
        for (t in 7L downTo 3L) assertNotNull(dock.testMenuAt(DockView.DictRow(t)), "dictation $t is listed")
        assertNull(dock.testMenuAt(DockView.DictRow(2)), "just the newest five")
        // ‹ goes back to the menu
        menu(DockView.MenuBack)
        assertEquals(DockView.MenuPage.MAIN, dock.testMenuPage)
        menu(DockView.MenuItem.DICTATIONS)
        menu(DockView.DictRow(5))
        assertEquals(listOf("PASTE_TYPED 5"), dictationActions)
        assertFalse(dock.testMenu)
    }

    @Test fun holdingADictationOffersAsSaidCleanUpAndDelete() {
        dock.dictations = listOf(DictationHistory.Entry(42, "um so tell shauna yes", "Tell Siona yes."), DictationHistory.Entry(41, "older", "Older."))
        menu(DockView.MenuItem.DICTATIONS)
        val row = assertNotNull(dock.testMenuAt(DockView.DictRow(42)))
        assertNull(dock.testMenuAt(DockView.DictOpt(42, Bar.DictationAction.RECLEAN)), "no options until it's held")
        touch(MotionEvent.ACTION_DOWN, row); idle(600); touch(MotionEvent.ACTION_UP, row); idle(20)
        relayout()
        assertEquals(42L, dock.testMenuHeld)
        assertEquals(emptyList(), dictationActions, "a hold doesn't paste it")
        val opts = listOf(Bar.DictationAction.PASTE_HEARD, Bar.DictationAction.RECLEAN, Bar.DictationAction.DELETE).map { assertNotNull(dock.testMenuAt(DockView.DictOpt(42, it))) }
        val heldRow = assertNotNull(dock.testMenuAt(DockView.DictRow(42)))
        assertTrue(opts.all { it.y > heldRow.y + 20 * d }, "under the row, with room")
        // clean up: again and copied, with the list left up to watch
        menu(DockView.DictOpt(42, Bar.DictationAction.RECLEAN))
        assertEquals(listOf("RECLEAN 42"), dictationActions)
        assertTrue(dock.testMenu)
        assertNull(dock.testMenuHeld)
        // while one is being cleaned, Clean up waits
        dock.recleaning = 42
        val r2 = assertNotNull(dock.testMenuAt(DockView.DictRow(42)))
        touch(MotionEvent.ACTION_DOWN, r2); idle(600); touch(MotionEvent.ACTION_UP, r2); idle(20); relayout()
        menu(DockView.DictOpt(42, Bar.DictationAction.RECLEAN))
        assertEquals(listOf("RECLEAN 42"), dictationActions)
        // as said: pasted before cleanup, and the menu closes
        menu(DockView.DictOpt(42, Bar.DictationAction.PASTE_HEARD))
        assertEquals(listOf("RECLEAN 42", "PASTE_HEARD 42"), dictationActions)
        assertFalse(dock.testMenu)
    }

    @Test fun backspaceWorksWhileDictating() {
        tap(DockView.Act.MIC)
        relayout()
        assertFalse(dock.testHas(DockView.Act.DISCARD), "no ✕: swipe left cancels")
        tap(DockView.Act.BACKSPACE)
        assertEquals<List<Any>>(listOf(Bar.Key.DELETE), keys)
        assertTrue(dock.testTalking, "still dictating")
        // held: keeps deleting, and letting go isn't one more
        val p = at(DockView.Act.BACKSPACE)
        touch(MotionEvent.ACTION_DOWN, p)
        idle(1_000)
        touch(MotionEvent.ACTION_UP, p)
        assertTrue(keys.size > 3, "repeats while held: ${keys.size}")
        assertTrue(dock.testTalking)
    }

    @Test fun swipingThePurplePillUpWavesVoiceBarOff() {
        tap(DockView.Act.MIC)
        relayout()
        dock.showCommand("sen", false)
        val p = at(DockView.Act.MIC)
        touch(MotionEvent.ACTION_DOWN, p)
        for (i in 1..6) { touch(MotionEvent.ACTION_MOVE, PointF(p.x + i, p.y - i * 8 * d)); idle(10) }
        touch(MotionEvent.ACTION_UP, PointF(p.x + 6, p.y - 48 * d))
        assertEquals(listOf("start", "dismiss"), talk, "waved off, not finished, not sent")
        assertTrue(dock.testTalking)
    }

    @Test fun anUpSwipeOnTheOrdinaryPillDoesNothing() {
        tap(DockView.Act.MIC)
        relayout()
        val p = at(DockView.Act.MIC)
        touch(MotionEvent.ACTION_DOWN, p)
        for (i in 1..6) { touch(MotionEvent.ACTION_MOVE, PointF(p.x, p.y - i * 8 * d)); idle(10) }
        touch(MotionEvent.ACTION_UP, PointF(p.x, p.y - 48 * d))
        assertFalse(talk.contains("dismiss"))
    }

    @Test fun theCursorPanelHasSelectAll() {
        tap(DockView.Act.CURSOR)
        relayout()
        assertTrue(dock.testHas(DockView.Act.CHIP_SELECT_ALL))
        tap(DockView.Act.CHIP_SELECT_ALL)
        assertEquals(listOf(Bar.EditAction.SELECT_ALL), edits)
    }

    @Test fun theHintShowsAtTheStartThenOnlyAfterThreeQuietSecondsEveryTen() {
        tap(DockView.Act.MIC)
        val t0 = android.os.SystemClock.uptimeMillis()
        assertEquals(1f, dock.testHint(t0), "shown as dictation starts")
        assertEquals(0f, dock.testHint(t0 + 2_800), "waveform once it has played")
        idle(2_500); dock.heardSpeech()           // talking: no hint
        val h = android.os.SystemClock.uptimeMillis()
        assertEquals(0f, dock.testHint(h + 2_500), "not before 3 s of quiet")
        assertEquals(1f, dock.testHint(h + 3_000 + 1_000), "flashes after 3 s of quiet")
        assertEquals(0f, dock.testHint(h + 3_000 + 3_000), "then the waveform")
        assertEquals(1f, dock.testHint(h + 13_000 + 1_000), "and again 10 s later if it's still quiet")
    }

    private fun swipe(dx: Float) {
        val p = at(DockView.Act.MIC)
        touch(MotionEvent.ACTION_DOWN, p)
        for (i in 1..8) { touch(MotionEvent.ACTION_MOVE, PointF(p.x + dx * i / 8, p.y)); idle(30) }
        idle(SWIPE_HOLD_MS + 50) // held at the mark: the buzz, then the thunk
        touch(MotionEvent.ACTION_UP, PointF(p.x + dx, p.y))
        idle(20)
    }

    private fun slideToSend() {
        Prefs.get(activity).edit().putBoolean(Prefs.SEND_HOLD, false).commit()
        dock.reloadSettings()
    }

    @Test fun slideToSendReachingTheMarkAndLettingGoSends() {
        slideToSend()
        tap(DockView.Act.MIC)
        relayout()
        val p = at(DockView.Act.MIC)
        val dx = dock.testSwipeMark() + 10f
        touch(MotionEvent.ACTION_DOWN, p)
        for (i in 1..8) { touch(MotionEvent.ACTION_MOVE, PointF(p.x + dx * i / 8, p.y)); idle(30) }
        touch(MotionEvent.ACTION_UP, PointF(p.x + dx, p.y))
        idle(20)
        assertEquals(listOf("start", "polish", "send"), talk, "no hold needed")
    }

    @Test fun slideToSendAFlickShortOfTheMarkSends() {
        slideToSend()
        tap(DockView.Act.MIC)
        relayout()
        val p = at(DockView.Act.MIC)
        val mark = dock.testSwipeMark()
        touch(MotionEvent.ACTION_DOWN, p)
        // fast: 60% of the way in a few frames, let go still moving
        for (i in 1..4) { touch(MotionEvent.ACTION_MOVE, PointF(p.x + mark * 0.6f * i / 4, p.y)); idle(8) }
        touch(MotionEvent.ACTION_UP, PointF(p.x + mark * 0.6f, p.y))
        idle(20)
        assertEquals(listOf("start", "polish", "send"), talk, "the flick carries it past the mark")
    }

    @Test fun slideToSendASlowStopShortOfTheMarkSpringsBack() {
        slideToSend()
        tap(DockView.Act.MIC)
        relayout()
        val p = at(DockView.Act.MIC)
        val mark = dock.testSwipeMark()
        touch(MotionEvent.ACTION_DOWN, p)
        for (i in 1..8) { touch(MotionEvent.ACTION_MOVE, PointF(p.x + mark * 0.6f * i / 8, p.y)); idle(30) }
        idle(200) // came to rest
        touch(MotionEvent.ACTION_UP, PointF(p.x + mark * 0.6f, p.y))
        idle(20)
        assertEquals(listOf("start"), talk)
        assertTrue(dock.testTalking)
    }

    @Test fun theOpenMenuTakesEveryTouchSoATapAwayClosesIt() {
        assertFalse(dock.catchesEveryTouch())
        tap(DockView.Act.MORE); relayout()
        assertTrue(dock.testMenu)
        assertTrue(dock.catchesEveryTouch(), "a tap above the bar comes to the bar, not the app")
        assertEquals(activity.resources.displayMetrics.heightPixels, dock.height)
        touch(MotionEvent.ACTION_DOWN, PointF(10f, 2f)); touch(MotionEvent.ACTION_UP, PointF(10f, 2f)); idle(20)
        assertFalse(dock.testMenu, "a tap away closes it")
        assertFalse(dock.catchesEveryTouch())
    }

    @Test fun lettingGoAtTheMarkBeforeTheThunkDoesNothing() {
        tap(DockView.Act.MIC)
        relayout()
        val p = at(DockView.Act.MIC)
        val dx = dock.testSwipeMark() + 10f
        touch(MotionEvent.ACTION_DOWN, p)
        for (i in 1..8) { touch(MotionEvent.ACTION_MOVE, PointF(p.x + dx * i / 8, p.y)); idle(30) }
        idle(SWIPE_HOLD_MS / 3)
        touch(MotionEvent.ACTION_UP, PointF(p.x + dx, p.y))
        idle(20)
        assertEquals(listOf("start"), talk, "not held long enough: still listening, nothing sent")
        assertTrue(dock.testTalking)
    }

    @Test fun aQuickSlidTapOnTheVoicePillFinishesWithoutSending() {
        // a tap whose finger slid past the mark in a moment is a tap: it finishes, never sends or throws away
        for (sign in listOf(1f, -1f)) {
            talk.clear()
            tap(DockView.Act.MIC)
            relayout()
            val dx = sign * (dock.testSwipeMark() + 10f)
            val p = at(DockView.Act.MIC)
            touch(MotionEvent.ACTION_DOWN, p)
            for (i in 1..8) { touch(MotionEvent.ACTION_MOVE, PointF(p.x + dx * i / 8, p.y)); idle(5) }
            touch(MotionEvent.ACTION_UP, PointF(p.x + dx, p.y))
            idle(20)
            assertEquals(listOf("start", "polish"), talk)
            assertFalse(dock.testTalking)
            dock.hideVoice(); idle(600); relayout()
        }
    }

    @Test fun swipingTheVoicePillRightFinishesThenSends() {
        tap(DockView.Act.MIC)
        relayout()
        swipe(dock.testSwipeMark() + 10f)
        assertEquals(listOf("start", "polish", "send"), talk)
        assertFalse(dock.testTalking)
    }

    @Test fun swipingTheVoicePillLeftCancels() {
        tap(DockView.Act.MIC)
        relayout()
        swipe(-(dock.testSwipeMark() + 10f))
        assertEquals(listOf("start", "cancel"), talk)
        assertFalse(dock.testTalking)
    }

    @Test fun aShortSwipeSpringsBackAndKeepsListening() {
        tap(DockView.Act.MIC)
        relayout()
        swipe(dock.testSwipeMark() * 0.6f)
        assertEquals(listOf("start"), talk)
        assertTrue(dock.testTalking)
    }

    @Test fun holdingTheVoicePillNoLongerSends() {
        tap(DockView.Act.MIC)
        relayout()
        val p = at(DockView.Act.MIC)
        touch(MotionEvent.ACTION_DOWN, p)
        idle(800)
        touch(MotionEvent.ACTION_UP, p)
        assertEquals(listOf("start", "polish"), talk)
    }

    @Test fun voiceBarTurnsThePillToACommandPreview() {
        tap(DockView.Act.MIC)
        relayout()
        dock.showCommand("send", understood = true)
        assertEquals("send", dock.testCommand)
        tap(DockView.Act.MIC)
        assertEquals(null, dock.testCommand, "finishing puts it back")
    }

    @Test fun voiceBarIsNothingAtRest() {
        val before = dock.testItem(DockView.Act.MIC)
        dock.showCommand("", false)
        relayout()
        assertEquals(null, dock.testCommand, "no wake word, so no purple pill while idle")
        assertEquals(before, dock.testItem(DockView.Act.MIC), "the Voice pill keeps its place")
        assertTrue(dock.testItem(DockView.Act.CURSOR) != null, "Cursor isn't covered")
    }

    @Test fun polishingStaysInTheRecordingPillsPlace() {
        tap(DockView.Act.MIC)
        relayout()
        val pill = dock.testItem(DockView.Act.MIC)!!
        tap(DockView.Act.MIC)
        dock.showCleaning("raw words")
        relayout()
        val polishing = dock.testItem(DockView.Act.MIC)!!
        assertEquals(pill.left, polishing.left, 1f)
        assertEquals(pill.right, polishing.right, 1f)
        val x = dock.testItem(DockView.Act.BACKSPACE)
        assertTrue(x != null, "⌫ stays, ghosted")
        tap(DockView.Act.BACKSPACE)
        assertEquals(Bar.Voice.CLEANING, dock.voice, "the ghosted ⌫ does nothing")
        assertTrue(keys.none { it == Bar.Key.DELETE })
    }

    @Test fun aMessageWithAnActionRunsItOnTap() {
        var opened = 0
        dock.showMessage("Way back from Gboard is off") { opened++ }
        relayout()
        tap(DockView.Act.MIC)
        assertEquals(1, opened)
        assertEquals(Bar.Voice.OFF, dock.voice)
        assertEquals(emptyList<String>(), talk, "the tap didn't start dictation")
    }

    @Test fun keyboardMicrophoneOpensVoicebarAndStartsListening() {
        tap(DockView.Act.KEYBOARD)
        relayout()
        val r = dock.testKeys.testVoiceButton
        val p = PointF(r.centerX(), r.centerY() + dock.testBarTop)
        touch(MotionEvent.ACTION_DOWN, p)
        touch(MotionEvent.ACTION_UP, p)
        idle(20)
        assertTrue(dock.testTalking)
        assertEquals(listOf("keys open", "start", "keys closed"), talk)
        assertEquals(DockView.Drawer.NONE, dock.drawer)
    }

    @Test fun comingBackFromGboardStartsListeningRightAway() {
        dock.startVoice()
        idle(20)
        assertTrue(dock.testTalking)
        assertEquals(listOf("start"), talk)
        dock.startVoice()  // a second request while already listening does nothing
        assertEquals(listOf("start"), talk)
    }

    @Test fun theVoicePillGrowsRatherThanJumping() {
        dock.settle()
        val before = dock.testAnimRect("voice")!!.width()
        tap(DockView.Act.MIC)
        dock.testFrame(); idle(16); dock.testFrame(); idle(16); dock.testFrame()
        val mid = dock.testAnimRect("voice")!!.width()
        dock.settle()
        val after = dock.testAnimRect("voice")!!.width()
        assertTrue(mid > before && mid < after, "mid-way: $before < $mid < $after")
    }

    @Test fun silenceFinishesWithoutForcingPolish() {
        tap(DockView.Act.MIC)
        idle(9_000)
        dock.heardSpeech()
        idle(9_000)
        assertEquals(listOf("start"), talk.filter { it != "quiet" }, "speech restarts the clock")
        idle(1_500)
        assertEquals(listOf("start", "end"), talk.filter { it != "quiet" })
    }

    @Test fun afterFiveQuietSecondsThePillDrains() {
        tap(DockView.Act.MIC)
        idle(4_000)
        assertEquals(1f, dock.testDrain(), "not yet")
        idle(3_000)
        val mid = dock.testDrain()
        assertTrue(mid in 0.3f..0.8f, "$mid")
        dock.heardSpeech()
        assertEquals(1f, dock.testDrain(), "speech refills it")
    }




    private fun useEqualBar() {
        Prefs.get(activity).edit { }
        dock.reloadSettings()
        relayout()
    }

    @Test fun equalBarHasSevenPillsInOrderWithVoiceTheWideOne() {
        useEqualBar()
        val order = listOf(DockView.Act.MORE, DockView.Act.SPACE_ALT, DockView.Act.CURSOR, DockView.Act.KEYBOARD,
            DockView.Act.MIC, DockView.Act.BACKSPACE, DockView.Act.ENTER).map { assertNotNull(dock.testItem(it), "$it is on the bar") }
        for (i in 1 until order.size) {
            assertTrue(order[i - 1].right < order[i].left, "left to right in order")
            assertEquals(order[0].width() * (if (i == 4) 1.6f /* Voice's weight */ else 1f), order[i].width(), 0.5f)
        }
    }

    @Test fun equalBarSpaceAndEnterTypeOnATap() {
        useEqualBar()
        tap(DockView.Act.SPACE_ALT)
        tap(DockView.Act.ENTER)
        assertEquals(listOf<Any>(Bar.Key.SPACE, Bar.Key.ENTER), keys)
    }

    @Test fun aSingleHoldRepeatsBackspaceAndReleaseStopsWithoutAnExtraDelete() {
        useEqualBar()
        val b = at(DockView.Act.BACKSPACE)
        touch(MotionEvent.ACTION_DOWN, b)
        idle(200)
        assertTrue(keys.isEmpty(), "the initial press still has time to flick up")
        idle(600)
        assertFalse(dock.testPicker)
        assertTrue(keys.size >= 4 && keys.all { it == Bar.Key.DELETE }, "repeated deletes, got $keys")
        val deleted = keys.size
        touch(MotionEvent.ACTION_UP, b)
        idle(500)
        assertEquals(deleted, keys.size)
    }

    @Test fun flickingUpFromBackspaceOpensItsChoicesWithoutDeleting() {
        useEqualBar()
        flickUpFrom(DockView.Act.BACKSPACE)
        idle(500)
        assertTrue(dock.testPicker)
        assertTrue(keys.isEmpty())
    }

    @Test fun theKeyRightOfVoiceIsASecondOwnKeyThatStaysWhileDictating() {
        useEqualBar()
        // Flick up from the slot, then set it to Paste.
        val b = at(DockView.Act.BACKSPACE)
        flickUpFrom(DockView.Act.BACKSPACE)
        val paste = assertNotNull(dock.testPickerRow(Bar.ExtraKey.PASTE))
        assertTrue(paste.x <= b.x + 1, "the column lines up with the key's right edge, over the bar")
        touch(MotionEvent.ACTION_DOWN, paste); touch(MotionEvent.ACTION_UP, paste); idle(20)
        assertEquals(emptyList(), edits, "set, not run")
        assertEquals("paste", Prefs.get(activity).getString(Prefs.BAR_KEY_RIGHT, null))
        assertEquals("space", Prefs.get(activity).getString(Prefs.BAR_KEY, Prefs.DEFAULT_BAR_KEY), "the left key is untouched")
        // while dictating it's still there, and still Paste
        tap(DockView.Act.MIC)
        relayout()
        assertTrue(dock.testHas(DockView.Act.BACKSPACE))
        tap(DockView.Act.BACKSPACE)
        assertEquals(listOf(Bar.EditAction.PASTE), edits)
        assertEquals(emptyList(), keys, "nothing deleted")
    }

    @Test fun theLeftKeyCanBeBackspaceToo() {
        sevenButtons("backspace")
        val k = at(DockView.Act.SPACE_ALT)
        touch(MotionEvent.ACTION_DOWN, k)
        idle(800)
        touch(MotionEvent.ACTION_UP, k)
        assertTrue(keys.size >= 4 && keys.all { it == Bar.Key.DELETE }, "repeated deletes, got $keys")
    }

    @Test fun aHoldOnTheFloatingExtraKeyRepeatsBackspace() {
        floating()
        val key = at(DockView.Act.ENTER)
        touch(MotionEvent.ACTION_DOWN, key); idle(800); touch(MotionEvent.ACTION_UP, key)
        assertFalse(dock.testPicker)
        assertTrue(keys.size >= 4 && keys.all { it == Bar.Key.DELETE })
    }

    @Test fun aTapOnBackspaceDeletesOnce() {
        tap(DockView.Act.BACKSPACE)
        assertEquals(listOf<Any>(Bar.Key.DELETE), keys)
    }

    @Test fun aQuickDoubleTapDeletesTwiceAndCancelStopsRepeating() {
        val b = at(DockView.Act.BACKSPACE)
        tap(DockView.Act.BACKSPACE); idle(80); tap(DockView.Act.BACKSPACE)
        assertEquals(listOf<Any>(Bar.Key.DELETE, Bar.Key.DELETE), keys)
        touch(MotionEvent.ACTION_DOWN, b)
        idle(400)
        assertTrue(keys.size > 2)
        val deleted = keys.size
        touch(MotionEvent.ACTION_CANCEL, b)
        idle(500)
        assertEquals(deleted, keys.size)
    }

    /** A finger at [screenY] on the screen while the keyboard's window has its top at [windowTop] (the view's y is the difference). */
    private fun touchScreen(action: Int, x: Float, screenY: Float, windowTop: Float) {
        if (action == MotionEvent.ACTION_DOWN) downTime = SystemClock.uptimeMillis()
        val e = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, x, screenY, 0)
        e.offsetLocation(0f, -windowTop)
        assertEquals(screenY, e.rawY, "the event keeps its place on the screen")
        dock.dispatchTouchEvent(e); e.recycle()
    }

    @Test fun holdingTheKeyboardsHandleResizesItAndTheHeightIsKept() {
        tap(DockView.Act.KEYBOARD)
        relayout()
        val before = dock.height
        // the keyboard's window sits on the screen's bottom edge, so it moves up as it grows
        val screenBottom = 2400f
        fun top() = screenBottom - dock.height
        val h = dock.testKeys.testHandle
        val x = h.centerX()
        val y0 = h.centerY() + dock.testBarTop + top()
        touchScreen(MotionEvent.ACTION_DOWN, x, y0, top()); idle(PopKeys.HANDLE_HOLD_MS + 50)
        assertTrue(dock.testKeys.resizing)
        // up 40 dp on the screen: the keyboard grows 40 dp
        touchScreen(MotionEvent.ACTION_MOVE, x, y0 - 40 * d, top())
        relayout()
        assertEquals(before + 40 * d, dock.height.toFloat(), 2f)
        // the view has grown, but the window moves up a frame later: a finger holding still, reported in the
        // old window's coordinates, leaves the height alone (it used to read as a drag, and the grip ran away)
        val staleTop = top() + 40 * d
        touchScreen(MotionEvent.ACTION_MOVE, x, y0 - 40 * d, staleTop)
        relayout()
        assertEquals(before + 40 * d, dock.height.toFloat(), 2f)
        // and once the window has caught up, still the same
        touchScreen(MotionEvent.ACTION_MOVE, x, y0 - 40 * d, top())
        relayout()
        assertEquals(before + 40 * d, dock.height.toFloat(), 2f)
        touchScreen(MotionEvent.ACTION_UP, x, y0 - 40 * d, top()); idle(20)
        assertEquals(DockView.Drawer.KEYS, dock.drawer, "the grip never closes it")
        assertEquals(274, Prefs.get(activity).getInt(Prefs.KEYS_HEIGHT_PORTRAIT, 0))
        assertFalse(Prefs.get(activity).contains(Prefs.KEYS_HEIGHT_LANDSCAPE), "sideways keeps its own")
        // closed and opened again, and after the settings are read again: still that height
        pullKeysDown(); relayout()
        dock.reloadSettings()
        tap(DockView.Act.KEYBOARD); relayout()
        assertEquals(before + 40 * d, dock.height.toFloat(), 2f)
    }

    /** The keyboard's key [label]'s middle, in the view's coordinates. */
    private fun keyMiddle(label: String) = assertNotNull(dock.testKeys.testKey(label), label).let { PointF(it.centerX(), it.centerY() + dock.testBarTop) }

    /** The open keyboard's side keys are inside the strips that keep the system's back gesture off, at the screen's very edge. */
    private fun assertSideKeysExcluded() {
        val rects = dock.keysGestureExclusion()
        assertEquals(2, rects.size, "a strip down each side")
        assertEquals(rects, dock.systemGestureExclusionRects, "handed to the system")
        val (left, right) = rects
        for (k in listOf("q", "a", "z")) assertTrue(left.contains(0, keyMiddle(k).y.toInt()), "$k's row at the left edge")
        val back = assertNotNull(dock.testKeys.testKind(PopKeys.Kind.BACK)).centerY() + dock.testBarTop
        for (y in listOf(keyMiddle("p").y, keyMiddle("l").y, back)) assertTrue(right.contains(dock.width - 1, y.toInt()), "the right edge at $y")
        // the bottom row (?123 … ↵) too, and the whole panel from its top
        val bottomRow = assertNotNull(dock.testKeys.testKind(PopKeys.Kind.ENTER)).centerY() + dock.testBarTop
        assertTrue(left.contains(0, bottomRow.toInt()) && right.contains(dock.width - 1, bottomRow.toInt()))
        assertTrue(left.top <= dock.testKeys.testHandle.top + dock.testBarTop + 1, "from the panel's top")
        assertTrue(left.top >= 0 && left.bottom <= dock.height, "inside the keyboard's window")
        assertTrue(left.width() >= (48 * d).toInt() - 1 && right.width() >= (48 * d).toInt() - 1, "wide enough for the gesture's edge zone")
    }

    @Test fun theOpenKeyboardKeepsTheBackGestureOffItsSideKeys() {
        // the bar alone leaves the edges to the system
        assertTrue(dock.keysGestureExclusion().isEmpty())
        assertTrue(dock.systemGestureExclusionRects.isEmpty())
        tap(DockView.Act.KEYBOARD)
        // from the moment it opens, before its rise is done: the window already has the room
        dock.measure(View.MeasureSpec.makeMeasureSpec(dock.width, View.MeasureSpec.EXACTLY), 0)
        dock.layout(0, 0, dock.width, dock.measuredHeight)
        val opening = dock.keysGestureExclusion()
        assertEquals(2, opening.size)
        assertEquals(opening, dock.systemGestureExclusionRects)
        relayout()
        assertEquals(opening, dock.keysGestureExclusion(), "the same as when it's settled")
        assertSideKeysExcluded()

        // resized with the handle's grip: the strips follow the keyboard's new top
        val screenBottom = 2400f
        fun top() = screenBottom - dock.height
        val before = dock.keysGestureExclusion()[0]
        val h = dock.testKeys.testHandle
        val y0 = h.centerY() + dock.testBarTop + top()
        touchScreen(MotionEvent.ACTION_DOWN, h.centerX(), y0, top()); idle(PopKeys.HANDLE_HOLD_MS + 50)
        touchScreen(MotionEvent.ACTION_MOVE, h.centerX(), y0 - 40 * d, top())
        relayout()
        touchScreen(MotionEvent.ACTION_UP, h.centerX(), y0 - 40 * d, top()); idle(20)
        relayout()
        val after = dock.keysGestureExclusion()[0]
        assertEquals(before.height() + 40 * d, after.height().toFloat(), 2f, "taller by what the keyboard grew")
        assertSideKeysExcluded()

        // closed: the edges are the system's again
        pullKeysDown(); relayout()
        assertEquals(DockView.Drawer.NONE, dock.drawer)
        assertTrue(dock.keysGestureExclusion().isEmpty())
        assertTrue(dock.systemGestureExclusionRects.isEmpty())
    }

    @Test fun dockedHintsAndMenusReserveTheirVisibleHeight() {
        dock.tip = DockView.Tip("voice", "Tap Voice", "Speak into the microphone", 1, 1)
        relayout()
        assertTrue(dock.floatRoom() > 0)
        assertEquals(0, dock.dockedContentTop())
        dock.tip = null
        tap(DockView.Act.MORE); relayout()
        val menuControl = assertNotNull(dock.testMenuAt(DockView.MenuEdit.CUT))
        assertTrue(dock.dockedContentTop() in 1 until menuControl.y.toInt())
        assertTrue(dock.dockedContentTop() < dock.floatRoom())
    }

    @Test fun parkedPillReservesItsCursorPanelAndRestoresTheBarHeight() {
        floating()
        val parkedTop = assertNotNull(dock.floatingInsets()).first
        tap(DockView.Act.CURSOR); relayout()
        val chip = assertNotNull(dock.testItem(DockView.Act.CHIP_SELECT_ALL))
        assertTrue(dock.floatingInsets()!!.first < chip.top)
        assertTrue(chip.top < parkedTop)
        tap(DockView.Act.CURSOR); relayout()
        assertEquals(parkedTop, dock.floatingInsets()!!.first)
    }

    @Test fun theOpenKeyboardIsAllKeyboardWindowDockedOrFloating() {
        for (float in listOf(false, true)) {
            if (float) floating()
            tap(DockView.Act.KEYBOARD)
            relayout()
            assertEquals(DockView.Drawer.KEYS, dock.drawer)
            // nothing see-through above it: the service reports the whole window (insets, touchable area) as the keyboard
            assertEquals(0, dock.floatRoom(), "floating=$float")
            assertNull(dock.floatingInsets(), "floating=$float: not the floating pill's partial touch area")
            // and the window holds all of it: the panel's top (its handle) to the bar's bottom
            assertTrue(dock.testKeys.testHandle.top + dock.testBarTop >= 0f, "floating=$float")
            assertTrue(dock.testBarTop + 52 * d <= dock.height + 1, "floating=$float")
            assertSideKeysExcluded()
            pullKeysDown(); relayout()
            assertTrue(dock.systemGestureExclusionRects.isEmpty(), "floating=$float: none once it's closed")
        }
    }

    private fun dragVoiceHandle(dx: Float, dy: Float, finish: Int = MotionEvent.ACTION_UP) {
        val start = PointF(dock.width / 2f, dock.testBarTop - 9 * d)
        val end = PointF(start.x + dx * d, start.y + dy * d)
        touch(MotionEvent.ACTION_DOWN, start)
        touch(MotionEvent.ACTION_MOVE, end)
        touch(finish, end)
    }

    @Test fun handleOpensLocalKeyboardReturnsToVoiceThenDismisses() {
        Prefs.get(activity).edit().putString(Prefs.ABC_TAP, Prefs.ABC_TAP_GBOARD).commit()
        dock.reloadSettings()
        relayout()
        dragVoiceHandle(0f, -24f)
        relayout()
        assertEquals(DockView.Drawer.KEYS, dock.drawer)
        assertEquals(0, toGboard)
        assertEquals(((52 + PopKeys.DEFAULT_HEIGHT_DP) * d).toInt(), dock.height)
        pullKeysDown(); relayout()
        assertEquals((70 * d).toInt(), dock.height)
        dragVoiceHandle(0f, 32f)
        assertEquals(listOf("keys open", "keys closed", "hide"), talk)
    }

    @Test fun handleIgnoresTapsSidewaysDragsAndCancelledGestures() {
        dragVoiceHandle(0f, 2f)
        dragVoiceHandle(40f, 17f)
        dragVoiceHandle(0f, -32f, MotionEvent.ACTION_CANCEL)
        assertTrue(talk.isEmpty())
        assertEquals(DockView.Drawer.NONE, dock.drawer)
    }

    @Test fun handleWhileDictatingUsesTheExistingPauseForTypingFlow() {
        tap(DockView.Act.MIC); relayout()
        idle(5000)
        assertEquals((70 * d).toInt(), dock.height)
        dragVoiceHandle(0f, -24f)
        assertEquals(DockView.Drawer.KEYS, dock.drawer)
        assertTrue("polish" in talk)
        assertFalse("send" in talk)
    }

    /** The dock drawn into a bitmap its own size, as the keyboard window shows it (nothing above it). */
    private fun frame(): Bitmap {
        relayout()
        return Bitmap.createBitmap(dock.width, dock.height, Bitmap.Config.ARGB_8888).also { dock.draw(Canvas(it)) }
    }

    /**
     * The docked surface's soft top edge: its top row a little darker than [surface] (by at most
     * [maxDarken]) across the whole width, lighter row by row, and exactly [surface] from 1.5 dp down.
     */
    private fun assertSoftTopEdge(surface: Int, maxDarken: Float): Bitmap {
        val top = assertNotNull(dock.testEdgeFadeTop(), "the docked voice bar draws its soft edge").toInt()
        assertEquals(dock.floatRoom(), top, "at the surface's own top edge")
        val b = frame()
        val x = (4 * d).toInt() // clear of the centered handle
        val rgb = listOf<(Int) -> Int>(Color::red, Color::green, Color::blue)
        for (px in listOf(x, dock.width - 1 - x)) {
            val edge = b.getPixel(px, top)
            for (c in rgb) {
                assertTrue(c(edge) < c(surface), "the top row is darker: ${Integer.toHexString(edge)} on ${Integer.toHexString(surface)}")
                assertTrue(c(edge) >= c(surface) * (1 - maxDarken) - 1, "and barely: ${Integer.toHexString(edge)} on ${Integer.toHexString(surface)}")
            }
        }
        val gone = top + kotlin.math.ceil(1.5f * d).toInt()
        for (y in top until gone) assertTrue(Color.red(b.getPixel(x, y + 1)) >= Color.red(b.getPixel(x, y)), "fading out at row ${y - top}")
        for (y in gone..gone + 3) assertEquals(surface, b.getPixel(x, y), "the plain surface ${y - top} px down")
        return b
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun theDockedVoiceBarHasASoftTopEdgeIdleAndDictating() {
        val surface = Palette(activity).disc
        assertSoftTopEdge(surface, 0.10f)
        assertEquals((70 * d).toInt(), dock.height, "the bar and its handle, no taller")
        tap(DockView.Act.MIC); dock.showListening(); idle(500)
        assertSoftTopEdge(surface, 0.10f)
        assertEquals((70 * d).toInt(), dock.height)
    }

    @Config(qualifiers = "+night")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun theSoftTopEdgeStaysFaintInTheDark() {
        val pal = Palette(activity)
        assertTrue(pal.dark)
        assertSoftTopEdge(pal.disc, 0.20f)
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun theSoftTopEdgeSitsOnTheAppsMatchedColor() {
        val seed = 0xFFE8F0E0.toInt()
        dock.setAppColor(seed)
        idle(1000)
        val matched = Palette.seeded(seed, Palette(activity))
        assertFalse(matched.dark)
        assertTrue(matched.disc != Palette(activity).disc, "a different surface than the theme's")
        assertSoftTopEdge(matched.disc, 0.10f)
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun theSoftTopEdgeStartsBelowATipsRoom() {
        dock.tip = DockView.Tip("voice", "Tap Voice", "Speak into the microphone", 1, 1)
        relayout(); idle(1000)
        assertTrue(dock.floatRoom() > 0)
        val b = assertSoftTopEdge(Palette(activity).disc, 0.10f)
        val top = dock.floatRoom()
        for (x in listOf((4 * d).toInt(), dock.width - 1 - (4 * d).toInt()))
            assertEquals(0, Color.alpha(b.getPixel(x, top - 1)), "the tip's room above the edge stays see-through")
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun theOpenTapKeyboardHasTheSameSoftTopEdge() {
        val surface = Palette(activity).disc
        tap(DockView.Act.KEYBOARD); relayout(); idle(1000)
        assertEquals(DockView.Drawer.KEYS, dock.drawer)
        assertTrue(dock.height > (200 * d).toInt(), "the keyboard's full surface")
        assertSoftTopEdge(surface, 0.10f)
        // its menu takes the whole screen, see-through above the keyboard: the edge stays at the surface's top
        val p = keysMenuKey()
        touch(MotionEvent.ACTION_DOWN, p); touch(MotionEvent.ACTION_UP, p); relayout(); idle(1000)
        assertTrue(dock.testMenu)
        assertTrue(dock.floatRoom() > 0, "room above the keyboard")
        val b = assertSoftTopEdge(surface, 0.10f)
        assertEquals(0, Color.alpha(b.getPixel((4 * d).toInt(), dock.floatRoom() - 1)), "the room above the edge stays see-through")
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun theTapKeyboardOpenedFromTheFloatingPillHasTheSoftTopEdgeToo() {
        floating()
        assertNull(dock.testEdgeFadeTop(), "the floating pill has none")
        tap(DockView.Act.KEYBOARD); relayout(); idle(1000)
        assertEquals(DockView.Drawer.KEYS, dock.drawer)
        assertSoftTopEdge(Palette(activity).disc, 0.10f)
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun theCursorPadFloatingAndCollapsedBarsHaveNoSoftEdge() {
        tap(DockView.Act.KEYBOARD); relayout(); idle(1000)
        pullKeysDown(); relayout(); idle(1000)
        assertEquals((70 * d).toInt(), dock.height, "back to the bar and its handle")
        assertEquals(0f, dock.testEdgeFadeTop(), "and its soft edge")
        tap(DockView.Act.CURSOR); relayout()
        assertEquals(DockView.Drawer.PAD, dock.drawer)
        assertNull(dock.testEdgeFadeTop(), "the cursor pad open")
        tap(DockView.Act.CURSOR); relayout(); idle(1000)
        floating()
        assertNull(dock.testEdgeFadeTop(), "floating")
        floating(collapsed = true)
        assertNull(dock.testEdgeFadeTop(), "collapsed")
    }

    @Test fun abcTapOpensOurKeyboardAndAHoldHandsOffToGboard() {
        tap(DockView.Act.KEYBOARD)
        relayout()
        assertEquals(DockView.Drawer.KEYS, dock.drawer)
        assertEquals(listOf("keys open"), talk)
        assertEquals(0, toGboard)
        // typing on it reaches the service
        val k = dock.testKeys.testKey("h")!!
        val p = PointF(k.centerX(), k.centerY() + dock.testBarTop)
        touch(MotionEvent.ACTION_DOWN, p); touch(MotionEvent.ACTION_UP, p); idle(20)
        assertEquals(listOf("h"), typed)
        // it has the bar's row: the bar's keys give way, and its bottom row sits in that row
        assertFalse(dock.testHas(DockView.Act.KEYBOARD) || dock.testHas(DockView.Act.MIC) || dock.testHas(DockView.Act.MORE))
        val menuKey = dock.testKeys.testKind(PopKeys.Kind.MENU)!!
        assertTrue(menuKey.bottom > 0f, "the ⋮ key is in the bar's row")
        // ⋮ opens the bar's menu over the keyboard; its dictations close back to the keyboard
        touch(MotionEvent.ACTION_DOWN, keysMenuKey()); touch(MotionEvent.ACTION_UP, keysMenuKey()); idle(20)
        relayout()
        assertTrue(dock.testMenu)
        menu(DockView.MenuItem.DICTATIONS)
        assertEquals(DockView.MenuPage.DICTATIONS, dock.testMenuPage)
        touch(MotionEvent.ACTION_DOWN, PointF(dock.width - 4f, 2f)); touch(MotionEvent.ACTION_UP, PointF(dock.width - 4f, 2f)); idle(20)
        relayout()
        assertFalse(dock.testMenu)
        assertEquals(DockView.Drawer.KEYS, dock.drawer)
        // pulling the handle down puts the bar back
        pullKeysDown()
        relayout()
        assertEquals(DockView.Drawer.NONE, dock.drawer)
        assertTrue(dock.testHas(DockView.Act.KEYBOARD))
        assertEquals(listOf("keys open", "keys closed"), talk, "the menu over the keyboard leaves it up")
        // the menu on its own still closes to the bar
        tap(DockView.Act.MORE)
        relayout()
        tap(DockView.Act.MORE)
        relayout()
        assertEquals(DockView.Drawer.NONE, dock.drawer)
        // a hold on ABC is Gboard
        val abc = at(DockView.Act.KEYBOARD)
        touch(MotionEvent.ACTION_DOWN, abc); idle(500); touch(MotionEvent.ACTION_UP, abc); idle(20)
        assertEquals(1, toGboard)
        assertEquals(DockView.Drawer.NONE, dock.drawer)
        // and so is a hold on the keyboard's ⋮
        tap(DockView.Act.KEYBOARD)
        relayout()
        val vb2 = keysMenuKey()
        touch(MotionEvent.ACTION_DOWN, vb2); idle(500); touch(MotionEvent.ACTION_UP, vb2); idle(20)
        relayout()
        assertEquals(2, toGboard)
        assertEquals(DockView.Drawer.NONE, dock.drawer)
    }

    @Test fun byDefaultATapIsGboardAndAHoldIsOurKeyboard() {
        Prefs.get(activity).edit().remove(Prefs.ABC_TAP).commit()
        dock.reloadSettings()
        relayout()
        tap(DockView.Act.KEYBOARD)
        assertEquals(1, toGboard)
        assertEquals(DockView.Drawer.NONE, dock.drawer)
        val abc = at(DockView.Act.KEYBOARD)
        touch(MotionEvent.ACTION_DOWN, abc); idle(500); touch(MotionEvent.ACTION_UP, abc); idle(20)
        relayout()
        assertEquals(DockView.Drawer.KEYS, dock.drawer)
    }

    @Test fun slidingAlongTheIdleVoicePillMovesTheCursor() {
        val s = at(DockView.Act.MIC)
        touch(MotionEvent.ACTION_DOWN, s)
        touch(MotionEvent.ACTION_MOVE, PointF(s.x + 40 * d, s.y))
        touch(MotionEvent.ACTION_UP, PointF(s.x + 40 * d, s.y))
        assertTrue(keys.isNotEmpty() && keys.all { it == Bar.Key.RIGHT }, "$keys")
    }

    @Test fun cursorBecomesTheTrackpadAndDone() {
        tap(DockView.Act.CURSOR)
        relayout()
        assertEquals(DockView.Drawer.PAD, dock.drawer)
        assertTrue(dock.testHas(DockView.Act.CHIP_PASTE))
        val p = at(DockView.Act.PAD)
        touch(MotionEvent.ACTION_DOWN, p)
        touch(MotionEvent.ACTION_MOVE, PointF(p.x - 30 * d, p.y))
        touch(MotionEvent.ACTION_UP, PointF(p.x - 30 * d, p.y))
        assertEquals("start", stick.first())
        assertEquals(listOf("tap", "end"), stick.takeLast(2))
        dock.canPaste = true
        tap(DockView.Act.CHIP_PASTE)
        assertEquals(listOf(Bar.EditAction.PASTE), edits)
        tap(DockView.Act.CURSOR) // now Done
        assertEquals(DockView.Drawer.NONE, dock.drawer)
    }

    @Test fun trackpadArrowsAreSingleTapsOnly() {
        tap(DockView.Act.CURSOR)
        relayout()
        val r = dock.testItem(DockView.Act.PAD)!!
        val left = PointF(r.left + 30 * d, r.centerY())
        val right = PointF(r.right - 30 * d, r.centerY())
        val up = PointF(r.centerX(), r.top + 20 * d)
        val down = PointF(r.centerX(), r.bottom - 20 * d)
        for ((p, want) in listOf(left to "step -1 0 aim", right to "step 1 0 aim", up to "step 0 -1 aim", down to "step 0 1 aim")) {
            stick.clear()
            touch(MotionEvent.ACTION_DOWN, p); idle(80); touch(MotionEvent.ACTION_UP, p); idle(20)
            assertEquals(listOf(want), stick.filter { it.startsWith("step") }, "a tap is one step")
        }
        // held on an arrow: no step and no repeat, it's the trackpad's hold-to-select
        stick.clear()
        touch(MotionEvent.ACTION_DOWN, left); idle(1500); touch(MotionEvent.ACTION_UP, left); idle(20)
        assertTrue(stick.none { it.startsWith("step") }, "$stick")
        assertTrue("select" in stick, "$stick")
        // a drag that starts on an arrow is a trackpad drag, never an arrow step
        stick.clear()
        touch(MotionEvent.ACTION_DOWN, left)
        touch(MotionEvent.ACTION_MOVE, PointF(left.x + 60 * d, left.y))
        touch(MotionEvent.ACTION_UP, PointF(left.x + 60 * d, left.y)); idle(20)
        val steps = stick.filter { it.startsWith("step") }
        assertTrue(steps.isNotEmpty() && steps.none { it.startsWith("step -1") }, "$stick")
    }

    private fun multi(action: Int, idx: Int, pts: List<PointF>) {
        val props = Array(pts.size) { i -> MotionEvent.PointerProperties().apply { id = i; toolType = MotionEvent.TOOL_TYPE_FINGER } }
        val coords = Array(pts.size) { i -> MotionEvent.PointerCoords().apply { x = pts[i].x; y = pts[i].y } }
        val a = if (action == MotionEvent.ACTION_MOVE) action else action or (idx shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
        val e = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), a, pts.size, props, coords, 0, 0, 1f, 1f, 0, 0, 0, 0)
        dock.dispatchTouchEvent(e); e.recycle()
    }

    @Test fun aSecondFingerKeepsASelectionGoing() {
        tap(DockView.Act.CURSOR)
        relayout()
        val p = at(DockView.Act.PAD)
        val thumb = PointF(p.x - 120 * d, p.y)
        touch(MotionEvent.ACTION_DOWN, thumb)
        idle(400)
        repeat(3) {
            val start = PointF(p.x, p.y)
            multi(MotionEvent.ACTION_POINTER_DOWN, 1, listOf(thumb, start))
            multi(MotionEvent.ACTION_MOVE, 0, listOf(thumb, PointF(start.x + 60 * d, start.y)))
            multi(MotionEvent.ACTION_POINTER_UP, 1, listOf(thumb, PointF(start.x + 60 * d, start.y)))
        }
        touch(MotionEvent.ACTION_UP, thumb)
        val cols = stick.filter { it.startsWith("step") && it.endsWith("sel") }.sumOf { it.split(" ")[1].toInt() }
        assertTrue(cols >= 18, "three strokes: $stick")
        assertFalse("tap" in stick)
        assertEquals("end", stick.last())
    }


    @Test fun theMenuOpensSettingsAndSwitches() {
        menu(DockView.MenuItem.SETTINGS)
        assertTrue(settings)
        assertFalse(dock.testMenu)
        menu(DockView.MenuItem.SWITCH)
        assertTrue(picker)
    }

    @Test fun theKeyboardsMenuKeyOpensTheSameList() {
        tap(DockView.Act.KEYBOARD)
        relayout()
        val k = keysMenuKey()
        touch(MotionEvent.ACTION_DOWN, k); touch(MotionEvent.ACTION_UP, k); idle(20)
        relayout()
        assertTrue(dock.testMenu)
        assertEquals(DockView.Drawer.KEYS, dock.drawer, "over the keyboard, which stays up")
        val paste = assertNotNull(dock.testMenuAt(DockView.MenuItem.PASTE))
        assertTrue(paste.y < keysMenuKey().y && paste.y >= 0, "above the key, on screen")
    }

    @Test fun everyStateDrawsMidAnimationToo() {
        val bmp = android.graphics.Bitmap.createBitmap(dock.width, 900, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bmp)
        fun frames() { repeat(4) { dock.draw(c); idle(16) } }
        frames()
        tap(DockView.Act.MIC); dock.showListening(); dock.showLevel(0.5f); dock.showLiveText("hello there"); frames()
        tap(DockView.Act.MIC); dock.showCleaning("hello there"); frames()
        dock.hideVoice(); dock.showMessage("Add an ElevenLabs key"); frames(); dock.hideVoice(); frames()
        tap(DockView.Act.CURSOR); relayout(); frames()
        tap(DockView.Act.CURSOR); frames(); tap(DockView.Act.MORE); relayout(); frames()
        menu(DockView.MenuItem.DICTATIONS); frames()
    }

    @Test fun theKeyboardsMenuTurnsOneHandedOnAndOff() {
        assertFalse(DockView.MenuItem.ONE_HAND in dock.testMenuItems().also { tap(DockView.Act.MORE); relayout() }.let { dock.testMenuItems() }, "not from the bar's own menu")
        tap(DockView.Act.MORE); relayout()
        tap(DockView.Act.KEYBOARD); relayout()
        val q0 = dock.testKeys.testKey("q")!!.left
        touch(MotionEvent.ACTION_DOWN, keysMenuKey()); touch(MotionEvent.ACTION_UP, keysMenuKey()); relayout()
        assertTrue(DockView.MenuItem.ONE_HAND in dock.testMenuItems())
        assertEquals(DockView.MenuItem.SWITCH, dock.testMenuItems().let { it[it.indexOf(DockView.MenuItem.ONE_HAND) + 1] })
        menu(DockView.MenuItem.ONE_HAND)
        assertEquals(PopKeys.Hand.RIGHT, dock.testKeys.hand, "right-handed to begin with")
        assertTrue(dock.testKeys.testKey("q")!!.left > q0)
        assertTrue(Prefs.get(activity).getBoolean(Prefs.ONE_HAND_NARROW, false))
        assertFalse(Prefs.get(activity).getBoolean(Prefs.ONE_HAND_WIDE, false), "a wide screen keeps its own")
        // its own key moves it, and the side is kept for next time
        dock.testKeys.testHandKey(PopKeys.Kind.HAND_MOVE)!!.let { PointF(it.centerX(), it.centerY() + dock.testBarTop) }.let {
            touch(MotionEvent.ACTION_DOWN, it); touch(MotionEvent.ACTION_UP, it); relayout()
        }
        assertEquals(PopKeys.Hand.LEFT, dock.testKeys.hand)
        assertEquals(Prefs.ONE_HAND_LEFT, Prefs.get(activity).getString(Prefs.ONE_HAND_SIDE, null))
        // the menu now offers full width
        touch(MotionEvent.ACTION_DOWN, keysMenuKey()); touch(MotionEvent.ACTION_UP, keysMenuKey()); relayout()
        assertFalse(DockView.MenuItem.ONE_HAND in dock.testMenuItems())
        menu(DockView.MenuItem.FULL_WIDTH)
        assertEquals(null, dock.testKeys.hand)
        assertFalse(Prefs.get(activity).getBoolean(Prefs.ONE_HAND_NARROW, true))
        // and on again, it goes back to the left
        touch(MotionEvent.ACTION_DOWN, keysMenuKey()); touch(MotionEvent.ACTION_UP, keysMenuKey()); relayout()
        menu(DockView.MenuItem.ONE_HAND)
        assertEquals(PopKeys.Hand.LEFT, dock.testKeys.hand)
        // a new keyboard (the settings reloaded) comes up as it was left
        dock.reloadSettings(); relayout()
        assertEquals(PopKeys.Hand.LEFT, dock.testKeys.hand)
    }

    @Test fun aRowLaidOutInSettingsPutsTheButtonsWhereTheyWereAskedAndDropsTheKeysTakenOff() {
        dock.reloadSettings(); relayout()
        val usualVoice = dock.testItem(DockView.Act.MIC)!!
        // Voice first and widest, no key right of it, the settings key on the far-right one
        Prefs.get(activity).edit()
            .putString(Prefs.BAR_LAYOUT, "voice:2.4,cursor:1,abc:1,menu:0.7,key_c:1")
            .putString(Prefs.BAR_KEY_ENTER, Bar.ExtraKey.TUNE.pref).commit()
        dock.reloadSettings(); relayout()
        val voice = dock.testItem(DockView.Act.MIC)!!
        val cursor = dock.testItem(DockView.Act.CURSOR)!!
        val menu = dock.testItem(DockView.Act.MORE)!!
        val last = dock.testItem(DockView.Act.ENTER)!!
        assertTrue(voice.left < cursor.left && cursor.left < menu.left && menu.left < last.left, "in the order asked")
        assertTrue(voice.width() > usualVoice.width(), "Voice is wider")
        assertTrue(menu.width() < cursor.width(), "the menu is slimmer")
        assertEquals(null, dock.testItem(DockView.Act.SPACE_ALT), "the key taken off is gone")
        assertEquals(null, dock.testItem(DockView.Act.BACKSPACE))
        // back to the usual row
        Prefs.get(activity).edit().remove(Prefs.BAR_LAYOUT).remove(Prefs.BAR_KEY_ENTER).commit()
        dock.reloadSettings(); relayout()
        assertEquals(usualVoice, dock.testItem(DockView.Act.MIC))
    }
}
