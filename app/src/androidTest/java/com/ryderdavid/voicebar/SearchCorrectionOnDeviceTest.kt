package com.ryderdavid.voicebar

import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.widget.EditText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ryderdavid.voicebar.voice.FutoContextLm
import com.ryderdavid.voicebar.voice.NextWordCheck
import com.ryderdavid.voicebar.voice.SmolLm
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Real Android editor + native models, offscreen in a separate app; never activates an IME. */
@RunWith(AndroidJUnit4::class)
class SearchCorrectionOnDeviceTest {
    @Test fun searchPolicyAndEditorTransaction() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("semanticProbe") == "true")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        check(context.packageName.endsWith(".semanticprobe"))
        check(SmolLm.ready(context))
        val known = context.assets.open("words_en.txt").bufferedReader().useLines { lines ->
            lines.map { it.substringBefore('\t').lowercase() }.toSet()
        }
        val smol = SmolLm.load(context)
        data class Case(val query: String, val want: String, val type: Int = 0x2a0001,
                        val action: Int = EditorInfo.IME_ACTION_SEARCH, val on: Boolean = true)
        val cases = listOf(
            Case("were going to the store", "we're going to the store"),
            Case("were on the plane!", "we're on the plane!"),
            Case("were going site:example.com", "were going site:example.com"),
            Case("\"were going\"", "\"were going\""),
            Case("were going example.com", "were going example.com"),
            Case("were going foo_bar", "were going foo_bar"),
            Case("were going to the store", "were going to the store", on = false),
            Case("were going", "were going", action = EditorInfo.IME_ACTION_DONE),
            Case("were going", "were going", type = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD),
            Case("were going", "were going", type = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI, action = EditorInfo.IME_ACTION_GO),
        )
        try {
            for (c in cases) {
                lateinit var editor: EditText
                lateinit var ic: InputConnection
                lateinit var info: EditorInfo
                lateinit var policy: TypingPolicy.Decision
                instrumentation.runOnMainSync {
                    editor = EditText(context).apply { inputType = c.type; imeOptions = c.action }
                    info = EditorInfo()
                    ic = editor.onCreateInputConnection(info)!!
                    c.query.forEach { ic.commitText(it.toString(), 1) }
                    val full = ic.getTextBeforeCursor(257, 0).toString() + ic.getTextAfterCursor(257, 0).toString()
                    policy = TypingPolicy.decide(info.inputType, info.imeOptions, full, c.on) { it.lowercase() in known }
                }
                if (info.inputType and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS != 0) assertFalse(policy.suggestions)
                if (policy.automatic == TypingPolicy.Automatic.SEMANTIC_SEARCH) {
                    assertFalse(policy.learn)
                    val next = c.query.substringAfter(' ').substringBefore(' ')
                    val p = NextWordCheck.Pending("were", "")
                    var guard: FutoContextLm? = null
                    val winner = try {
                        NextWordCheck.choose(p, next, smol::score, { before, words ->
                            val g = guard ?: FutoContextLm.load(context).also { guard = it }
                            g.score(before, words)
                        }, corroborate = true)
                    } finally { guard?.close() }
                    assertNotNull(winner)
                    instrumentation.runOnMainSync {
                        val change = SemanticEdit.apply(ic, p, next, winner!!)!!
                        assertEquals(c.want, editor.text.toString())
                        assertTrue(SemanticEdit.undo(ic, change))
                        assertEquals(c.query, editor.text.toString())
                        SemanticEdit.apply(ic, p, next, winner)
                    }
                }
                instrumentation.runOnMainSync { assertEquals(c.want, editor.text.toString()) }
                android.util.Log.i("SearchFieldProbe", "PASS: ${c.query} -> ${c.want}; predictions=${policy.suggestions}")
            }
        } finally { smol.close() }
    }
}
