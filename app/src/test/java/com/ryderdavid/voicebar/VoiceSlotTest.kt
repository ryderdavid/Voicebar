package com.ryderdavid.voicebar

import android.graphics.Rect
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Where the voice button sits on Gboard's top row when Gboard's voice key is off. */
@RunWith(RobolectricTestRunner::class)
class VoiceSlotTest {
    @Test fun initialScreenPositionSurvivesChangingRowsAndResetsOnHideAndRotation() {
        val service = org.robolectric.Robolectric.buildService(GboardButtonService::class.java).create().get()
        service.resources.displayMetrics.widthPixels = 1248
        service.resources.displayMetrics.heightPixels = 2400
        val shadow = org.robolectric.Shadows.shadowOf(service)
        // Geometry is independent of screenshot color sampling; Robolectric's synthetic
        // screenshot buffer cannot be wrapped as a GPU bitmap on this SDK.
        shadow.setTakeScreenshotErrorCode(android.accessibilityservice.AccessibilityService.ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS)
        org.robolectric.util.ReflectionHelpers.setField(service, "gboardCurrent", true)
        org.robolectric.util.ReflectionHelpers.setField(service, "wm", service.getSystemService(android.view.WindowManager::class.java))
        Prefs.get(service).edit().putString(Prefs.GBOARD_RETURN, Prefs.GBOARD_RETURN_MIC_KEY).commit()
        val root = android.view.accessibility.AccessibilityNodeInfo.obtain().apply {
            contentDescription = "Voice input"
            isVisibleToUser = true
        }
        val window = android.view.accessibility.AccessibilityWindowInfo.obtain()
        org.robolectric.Shadows.shadowOf(window).apply {
            setType(android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD)
            setBoundsInScreen(ime)
            setRoot(root)
        }
        fun update() {
            org.robolectric.util.ReflectionHelpers.callInstanceMethod<Unit>(service, "update", org.robolectric.util.ReflectionHelpers.ClassParameter.from(Boolean::class.javaPrimitiveType, false))
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(1500))
        }
        fun spot() = org.robolectric.util.ReflectionHelpers.getField<Rect?>(service, "initialMicSpot")
        root.setBoundsInScreen(Rect(1100, 1050, 1200, 1150))
        shadow.setWindows(listOf(window)); update()
        val initial = Rect(assertNotNull(spot()))
        root.setBoundsInScreen(Rect(900, 1200, 1000, 1300))
        update()
        assertEquals(initial, spot(), "suggestions and toolbar changes cannot move the captured key")
        shadow.setWindows(emptyList()); update()
        assertNull(spot())
        shadow.setWindows(listOf(window)); update()
        assertEquals(Rect(900, 1200, 1000, 1300), spot(), "a fresh appearance measures again")
        root.setBoundsInScreen(Rect(1700, 550, 1800, 650))
        service.resources.displayMetrics.widthPixels = 2400
        service.resources.displayMetrics.heightPixels = 1248
        org.robolectric.Shadows.shadowOf(window).setBoundsInScreen(Rect(0, 500, 2400, 1200))
        service.onConfigurationChanged(android.content.res.Configuration(service.resources.configuration).apply {
            orientation = android.content.res.Configuration.ORIENTATION_LANDSCAPE
        })
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(1500))
        assertEquals(Rect(1700, 550, 1800, 650), spot(), "rotation takes a fresh anchor")
    }

    @Test fun floatingDragKeepsTheOverlayHiddenUntilTheFinalMicPositionSettles() {
        val service = org.robolectric.Robolectric.buildService(GboardButtonService::class.java).create().get()
        val display = service.resources.displayMetrics
        display.widthPixels = 1080
        display.heightPixels = 2400
        val shadow = org.robolectric.Shadows.shadowOf(service)
        shadow.setTakeScreenshotErrorCode(android.accessibilityservice.AccessibilityService.ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS)
        org.robolectric.util.ReflectionHelpers.setField(service, "gboardCurrent", true)
        org.robolectric.util.ReflectionHelpers.setField(service, "wm", service.getSystemService(android.view.WindowManager::class.java))
        Prefs.get(service).edit().putString(Prefs.GBOARD_RETURN, Prefs.GBOARD_RETURN_MIC_KEY).commit()
        val root = android.view.accessibility.AccessibilityNodeInfo.obtain().apply {
            contentDescription = "Use voice typing"
            isVisibleToUser = true
        }
        val window = android.view.accessibility.AccessibilityWindowInfo.obtain()
        val windowShadow = org.robolectric.Shadows.shadowOf(window).apply {
            setType(android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD)
            setRoot(root)
        }
        shadow.setWindows(listOf(window))
        val looper = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
        fun update(top: Int, waitMs: Long) {
            windowShadow.setBoundsInScreen(Rect(130, top, 950, top + 680))
            root.setBoundsInScreen(Rect(841, top + 12, 934, top + 101))
            org.robolectric.util.ReflectionHelpers.callInstanceMethod<Unit>(service, "update", org.robolectric.util.ReflectionHelpers.ClassParameter.from(Boolean::class.javaPrimitiveType, false))
            looper.idleFor(java.time.Duration.ofMillis(waitMs))
        }
        fun slot() = org.robolectric.util.ReflectionHelpers.getField<android.view.View?>(service, "slot")
        update(1300, 900)
        assertNotNull(slot())
        update(1150, 170)
        assertNull(slot())
        update(950, 200)
        assertNull(slot(), "the next drag sample restarts the quiet period")
        looper.idleFor(java.time.Duration.ofMillis(330))
        assertNotNull(slot())
        assertEquals(Rect(841, 962, 934, 1051), org.robolectric.util.ReflectionHelpers.getField<Rect?>(service, "initialMicSpot"))
    }

    @Test fun dockedResizeIsDetectedEvenWhenAndroidReportsOnlyTheModalTouchRegion() {
        val screen = Rect(0, 0, 1080, 2400)
        val normal = GboardGeometry.Frame(Rect(0, 1517, 1080, 2400), Rect(0, 1517, 1080, 2274))
        val tooltip = normal.copy(touchable = Rect(0, 1396, 1080, 2400))
        assertFalse(GboardGeometry.moved(normal, tooltip, screen.width(), 20))
        val resizing = normal.copy(touchable = Rect(0, 128, 1080, 2400))
        assertTrue(resizing.dockedResize(screen, 20))
        val resized = GboardGeometry.Frame(Rect(0, 1262, 1080, 2400), Rect(0, 1262, 1080, 2274))
        assertTrue(GboardGeometry.moved(normal, resized, screen.width(), 20))
    }

    @Test fun aFloatingKeyboardCanMoveInsideTheSameFullscreenTouchRegion() {
        val screen = Rect(0, 0, 1080, 2400)
        val before = GboardGeometry.Frame(screen, Rect(175, 1400, 1069, 2050))
        val after = before.copy(holder = Rect(175, 900, 1069, 1550))
        assertFalse(after.dockedResize(screen, 20), "floating resize handles stay separate from docked Resize mode")
        assertTrue(GboardGeometry.moved(before, after, screen.width(), 20))
    }

    @Test fun floatingTouchRegionCanMoveBeforeGboardUpdatesItsKeyboardNodes() {
        val before = GboardGeometry.Frame(Rect(75, 1497, 969, 2274), Rect(75, 1497, 969, 2164))
        val duringDrag = before.copy(touchable = Rect(75, 1272, 969, 2049))
        assertTrue(GboardGeometry.floatingRegionMoved(before.touchable, duringDrag.touchable, 1080, 20))
        val toolbarPopup = before.copy(touchable = Rect(75, 1405, 969, 2274))
        assertFalse(GboardGeometry.floatingRegionMoved(before.touchable, toolbarPopup.touchable, 1080, 20))
    }

    private val ime = Rect(0, 1000, 1248, 1900)
    private val cy = 1100
    private fun slot(vararg row: Rect) = GboardButtonService.voiceSlot(row.toList(), ime, 100, 100, 30, cy, 10)

    @Test fun emptyRowGoesToTheRightEnd() {
        assertEquals(Rect(1118, 1050, 1218, 1150), slot(Rect(30, 1050, 130, 1150)))
    }

    @Test fun suggestionsUnderneathDontMoveIt() {
        // wide suggestion chips may be covered; the button stays at the right end
        assertEquals(1218, assertNotNull(slot(Rect(700, 1050, 1200, 1150))).right)
    }

    @Test fun anAiKeyAtTheRightEndPushesItLeft() {
        val ai = Rect(1110, 1050, 1210, 1150)
        val r = assertNotNull(slot(ai))
        assertTrue(r.right <= ai.left - 10, "sits left of the AI key")
        assertTrue(!Rect.intersects(r, ai))
    }

    @Test fun anAiKeyBesideTheSpotLeavesItAlone() {
        // Gboard already put its AI key just left of the empty spot (as in the screenshot)
        assertEquals(1218, assertNotNull(slot(Rect(1005, 1050, 1105, 1150))).right)
    }

    @Test fun aRowFullOfButtonsGivesUp() {
        val row = (0 until 12).map { Rect(30 + it * 102, 1050, 130 + it * 102, 1150) }.toTypedArray()
        assertNull(slot(*row))
    }
}
