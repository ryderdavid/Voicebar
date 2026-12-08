package com.ryderdavid.voicebar

import android.app.Activity
import android.graphics.RectF
import android.os.Bundle
import android.view.View
import android.widget.FrameLayout
import com.ryderdavid.voicebar.extensions.Extensions
import com.ryderdavid.voicebar.extensions.Manifest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** voicebar-c1w: the password manager's inline suggestions in the tap strip. */
@RunWith(RobolectricTestRunner::class)
class InlineAutofillTest {
    private lateinit var service: VoicebarService

    @Before fun setUp() {
        Extensions.reset()
        service = Robolectric.buildService(VoicebarService::class.java).create().get()
    }

    @Test fun theExtensionIsBuiltInCodeBackedAndOff() {
        val e = assertNotNull(Extensions.of(service).get(Manifest.INLINE_AUTOFILL))
        assertTrue(e.builtIn)
        assertEquals(Manifest.INLINE_AUTOFILL, e.manifest.native)
        assertTrue(e.manifest.suggestions.isEmpty())
        assertTrue(!Extensions.of(service).enabled(Manifest.INLINE_AUTOFILL))
        // a zip can't claim VoiceBar's own code
        val zip = """{"format":1,"id":"sneaky","name":"x","native":"inline-autofill"}"""
        assertTrue(assertFailsWith<Manifest.Invalid> { Manifest.parse(zip) }.problems.any { "native" in it })
    }

    @Test fun suggestionsAreAskedForOnlyWhenItsOn() {
        assertNull(service.onCreateInlineSuggestionsRequest(Bundle()), "off: the service's own menu, as before")
        Extensions.of(service).setEnabled(Manifest.INLINE_AUTOFILL, true)
        val request = assertNotNull(service.onCreateInlineSuggestionsRequest(Bundle()))
        assertEquals(InlineAutofill.MAX, request.maxSuggestionCount)
        val spec = request.inlinePresentationSpecs.single()
        val h = (InlineAutofill.CHIP_DP * service.resources.displayMetrics.density).toInt()
        assertEquals(h, spec.maxSize.height)
        assertTrue(spec.minSize.width < spec.maxSize.width)
    }

    @Test fun theChipsLieOverTheStripOnlyWhileTheKeysAreUp() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val root = service.onCreateInputView() as FrameLayout
        val dock = root.getChildAt(0) as DockView
        val chips = root.getChildAt(1) as InlineStrip
        activity.setContentView(root)
        assertNull(dock.inlineRect(), "no chips, nothing over the strip")
        chips.show(listOf(View(activity), View(activity)))
        assertEquals(2, chips.chips)
        dock.testSetBottomInset(0)
        dock.reloadSettings()
        dock.openKeys(remember = false)
        dock.settle()
        val width = (440 * dock.resources.displayMetrics.density).toInt()
        dock.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), 0)
        dock.layout(0, 0, width, dock.measuredHeight)
        dock.settle()
        val r = assertNotNull(dock.inlineRect())
        assertEquals(dock.testKeys.stripBounds.apply { offset(0f, dock.testBarTop) }, r)
        chips.place(r)
        assertEquals(View.VISIBLE, chips.visibility)
        val lp = chips.layoutParams as FrameLayout.LayoutParams
        assertEquals(r.top.toInt(), lp.topMargin)
        assertEquals(r.width().toInt(), lp.width)
        // a question in the strip, or the emoji page, keeps it
        dock.testKeys.offer = "Fix it?"
        assertNull(dock.inlineRect())
        dock.testKeys.offer = null
        dock.testCloseKeys()
        dock.settle()
        assertNull(dock.inlineRect(), "keys down: nowhere")
        chips.clear()
        assertEquals(View.GONE, chips.visibility)
        chips.place(RectF(0f, 0f, 10f, 10f))
        assertEquals(View.GONE, chips.visibility, "no chips, never shown")
    }
}
