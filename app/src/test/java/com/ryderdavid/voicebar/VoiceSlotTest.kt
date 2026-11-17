package com.ryderdavid.voicebar

import android.graphics.Rect
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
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
        assertEquals(initial, spot(), "suggestions, emoji and window resizing cannot move the captured key")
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
