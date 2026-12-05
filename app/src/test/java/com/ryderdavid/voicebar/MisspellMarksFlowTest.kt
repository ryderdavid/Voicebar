package com.ryderdavid.voicebar

import android.app.Activity
import android.os.Binder
import android.os.Looper
import android.text.InputType
import android.text.Spanned
import android.text.style.SuggestionSpan
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputBinding
import android.widget.EditText
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.util.ReflectionHelpers as R
import java.time.Duration
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** voicebar-bw3: red underlines on words not in the dictionary, cleared by your own fix, fixes in the strip. */
@RunWith(RobolectricTestRunner::class)
class MisspellMarksFlowTest {
    private lateinit var service: VoicebarService
    private lateinit var edit: EditText
    private lateinit var dock: DockView

    @Before fun setup() {
        service = Robolectric.buildService(VoicebarService::class.java).create().get()
        R.getField<ExecutorService>(service, "lexicalWork").submit {}.get(10, TimeUnit.SECONDS)
        shadowOf(Looper.getMainLooper()).idle()
        Prefs.get(service).edit().putBoolean(Prefs.AUTOCORRECT, true).putBoolean(Prefs.INSTANT_ONLY, true).commit()
        shadowOf(Looper.getMainLooper()).idle()
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        edit = EditText(activity)
        dock = DockView(activity, null)
        activity.setContentView(android.widget.LinearLayout(activity).apply { addView(edit); addView(dock) })
        R.setField(service, "bar", dock)
        R.setField(service, "keysOpen", true)
    }

    private fun field(text: String) {
        val type = InputType.TYPE_CLASS_TEXT; val options = EditorInfo.IME_ACTION_DONE
        edit.inputType = type; edit.imeOptions = options; edit.setText(text); edit.setSelection(text.length)
        edit.requestFocus()
        val info = EditorInfo().apply { inputType = type; imeOptions = options; packageName = "marks.test"; fieldId = 1; initialSelStart = text.length; initialSelEnd = text.length }
        val ic = object : android.view.inputmethod.InputConnectionWrapper(edit.onCreateInputConnection(info)!!, false) {
            override fun sendKeyEvent(event: android.view.KeyEvent) = edit.dispatchKeyEvent(event)
        }
        val ime = service.onCreateInputMethodInterface() as android.inputmethodservice.InputMethodService.InputMethodImpl
        ime.bindInput(InputBinding(ic, Binder(), 0, 0)); ime.startInput(ic, info)
    }
    private fun advance(ms: Long) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms)) }
    private fun moveTo(at: Int) {
        val old = edit.selectionStart
        edit.setSelection(at)
        service.onUpdateSelection(old, old, at, at, -1, -1)
    }
    /** The words with a red underline. */
    private fun underlined(): List<String> = edit.text.let { t ->
        t.getSpans(0, t.length, SuggestionSpan::class.java).filter { it.flags and SuggestionSpan.FLAG_MISSPELLED != 0 }
            .map { t.substring(t.getSpanStart(it), t.getSpanEnd(it)) }
    }
    @After fun finish() { service.onDestroy() }

    @Test fun aPauseUnderlinesAWordNotInTheDictionaryWithoutChangingIt() {
        field("I saw teh cat")
        service.onText(" ")
        advance(600)
        assertTrue(underlined().isEmpty())
        advance(200)
        assertEquals(listOf("teh"), underlined())
        assertEquals("I saw teh cat ", edit.text.toString())
        assertEquals(14, edit.selectionStart)
    }

    @Test fun aFixFromTheStripReplacesTheWholeWord() {
        field("I saw teh cat")
        service.onText(" ")
        advance(800)
        moveTo(7)
        val choices = dock.keyStripChoices
        assertTrue(choices.isNotEmpty() && choices.all { it.role == StripChoice.Role.SPELLING }, "$choices")
        assertEquals("the", choices.first().text)
        service.onStripChoice(choices.first())
        assertEquals("I saw the cat ", edit.text.toString())
        assertEquals(9, edit.selectionStart)
        assertTrue(underlined().isEmpty())
    }

    @Test fun yourOwnFixClearsTheUnderline() {
        field("I saw teh cat")
        service.onText(" ")
        advance(800)
        moveTo(9)
        service.onKey(Bar.Key.DELETE, false); service.onKey(Bar.Key.DELETE, false)
        service.onText("h"); service.onText("e")
        assertEquals("I saw the cat ", edit.text.toString())
        advance(800)
        assertTrue(underlined().isEmpty(), "${underlined()}")
        assertEquals("I saw the cat ", edit.text.toString())
        assertEquals(9, edit.selectionStart)
    }

    @Test fun noUnderlinesWhileTypingCleanupIsOn() {
        Prefs.get(service).edit().putBoolean(Prefs.INSTANT_ONLY, false).putBoolean(Prefs.CLOUD_TYPING, false).commit()
        shadowOf(Looper.getMainLooper()).idle()
        field("I saw teh cat")
        service.onText(" ")
        advance(800)
        assertTrue(underlined().isEmpty())
    }
}
