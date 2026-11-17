package com.ryderdavid.voicebar

import android.app.Activity
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.StyleSpan
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import kotlin.test.*

@RunWith(RobolectricTestRunner::class)
class TypingCheckHighlightTest {
    private fun editor(text: String): EditText {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        return EditText(activity).apply { activity.setContentView(this); setText(text); setSelection(text.length) }
    }
    @Test fun checkingAndCorrectedColorsAreTransientAndDoNotChangeTextOrCursor() {
        val text = "Work until this is solved"
        val edit = editor(text)
        val ic = edit.onCreateInputConnection(EditorInfo())!!
        val hint = TypingCheckHighlight()
        assertTrue(hint.show(ic, text, text.length, listOf(0 until text.length), false))
        assertEquals(listOf(TypingCheckHighlight.CHECKING), edit.text.getSpans(0, text.length, BackgroundColorSpan::class.java).map { it.backgroundColor })
        assertEquals(text, edit.text.toString()); assertEquals(text.length, edit.selectionStart)
        hint.clear()
        assertTrue(edit.text.getSpans(0, text.length, BackgroundColorSpan::class.java).isEmpty())
        assertTrue(hint.show(ic, text, text.length, listOf(0 until 4), true))
        val span = edit.text.getSpans(0, text.length, BackgroundColorSpan::class.java).single()
        assertEquals(TypingCheckHighlight.CORRECTED, span.backgroundColor)
        assertEquals(0, edit.text.getSpanStart(span)); assertEquals(4, edit.text.getSpanEnd(span))
        hint.clear(); ic.commitText("!", 1)
        assertEquals("$text!", edit.text.toString())
    }
    @Test fun staleSnapshotSelectionAndRichFormattingAreNeverReplaced() {
        val text = "Keep this text"
        val edit = editor(text)
        val ic = edit.onCreateInputConnection(EditorInfo())!!
        val hint = TypingCheckHighlight()
        assertFalse(hint.show(ic, "Wrong content", text.length, listOf(0..3), false))
        edit.setSelection(0, 4)
        assertFalse(hint.show(ic, text, text.length, listOf(0..3), false))
        edit.setSelection(text.length)
        val bold = StyleSpan(android.graphics.Typeface.BOLD)
        edit.text.setSpan(bold, 0, 4, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        assertFalse(hint.show(ic, text, text.length, listOf(0..3), false))
        hint.clear()
        assertEquals(text, edit.text.toString()); assertEquals(0, edit.text.getSpanStart(bold))
    }
}
