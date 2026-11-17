package com.ryderdavid.voicebar

import android.text.InputType
import android.text.style.BackgroundColorSpan
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ryderdavid.voicebar.voice.ContextTypingCheck
import com.ryderdavid.voicebar.voice.TypingCleanup
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Real Android composing spans and editor transactions; no network or user editor access. */
@RunWith(AndroidJUnit4::class)
class TypingCleanupEditorOnDeviceTest {
    @Test fun checkingFlashAppendAndUndoPreserveTheEditor() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        assumeTrue(context.packageName.endsWith(".semanticprobe"))
        instrumentation.runOnMainSync {
            val original = "I signed in but in future your should try to do it."
            val corrected = original.replace("your should", "you should")
            val edit = EditText(context).apply {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                setText(original); setSelection(length())
            }
            val ic = edit.onCreateInputConnection(EditorInfo())!!
            val highlight = TypingCheckHighlight()
            assertTrue(highlight.show(ic, original, original.length, listOf(original.indices), false))
            var spans = edit.text.getSpans(0, edit.length(), BackgroundColorSpan::class.java)
            assertEquals(TypingCheckHighlight.CHECKING, spans.single().backgroundColor)
            assertEquals(original, edit.text.toString())
            highlight.clear()

            // A completed sentence can be replaced after the next sentence has begun.
            ic.commitText(" Next sentence 🐈", 1)
            val current = edit.text.toString()
            val segment = TypingCleanup.Segment(0, original, true)
            val range = segment.range(current, current.length)!!
            val plan = TypingCleanup.parse(original, "<text>$corrected</text>")!!
            val proposal = ContextTypingCheck.Proposal(ContextTypingCheck.Target(current,
                range.first, range.last + 1, emptyList(), contextKeyOverride = "probe"), plan.after)
            val change = SemanticEdit.applyContext(ic, proposal)!!
            val expected = corrected + " Next sentence 🐈"
            assertEquals(expected, edit.text.toString())
            assertEquals(expected.length, edit.selectionStart)
            assertTrue(highlight.show(ic, expected, expected.length, plan.ranges, true))
            spans = edit.text.getSpans(0, edit.length(), BackgroundColorSpan::class.java)
            assertEquals(TypingCheckHighlight.CORRECTED, spans.single().backgroundColor)
            assertEquals("you", edit.text.substring(edit.text.getSpanStart(spans.single()), edit.text.getSpanEnd(spans.single())))
            highlight.clear()
            assertTrue(SemanticEdit.undo(ic, change))
            assertEquals(current, edit.text.toString())
            assertEquals(current.length, edit.selectionStart)
            assertEquals(0, edit.text.getSpans(0, edit.length(), BackgroundColorSpan::class.java).size)

            // An old provider answer cannot replace source text edited by the app.
            edit.setText("Different text"); edit.setSelection(edit.length())
            assertNull(SemanticEdit.applyContext(ic, proposal))
            assertEquals("Different text", edit.text.toString())
        }
    }
}
