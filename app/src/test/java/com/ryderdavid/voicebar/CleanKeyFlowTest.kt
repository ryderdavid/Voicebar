package com.ryderdavid.voicebar

import android.app.Activity
import android.os.Binder
import android.os.Looper
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputBinding
import android.widget.EditText
import com.ryderdavid.voicebar.voice.TypingSentenceModel
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.util.ReflectionHelpers as R
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** voicebar-bw3: with "Correct only as you type", the cloud cleanup runs when the cleanup key is tapped. */
@RunWith(RobolectricTestRunner::class)
class CleanKeyFlowTest {
    private lateinit var service: VoicebarService
    private lateinit var edit: EditText
    private lateinit var dock: DockView
    private var completed = true
    private val requests = CopyOnWriteArrayList<String>()
    private val clean: (String) -> String = { it.replace("tmrw", "tomorrow").replace("teh", "the") }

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
        R.setField(service, "manualModel", object : TypingSentenceModel {
            override fun available(context: android.content.Context) = true
            override fun remote(context: android.content.Context) = true
            override fun check(context: android.content.Context, text: String, preserved: Collection<String>, before: String, active: () -> Boolean): TypingSentenceModel.Reply {
                requests += text
                return TypingSentenceModel.Reply(if (completed) "<text>${clean(text)}</text>" else null, completed)
            }
        })
        field("")
    }

    private fun field(text: String) {
        val type = InputType.TYPE_CLASS_TEXT; val options = EditorInfo.IME_ACTION_DONE
        edit.inputType = type; edit.imeOptions = options; edit.setText(text); edit.setSelection(text.length)
        edit.requestFocus()
        val info = EditorInfo().apply { inputType = type; imeOptions = options; packageName = "cleankey.test"; fieldId = 1; initialSelStart = text.length; initialSelEnd = text.length }
        val ic = edit.onCreateInputConnection(info)!!
        val ime = service.onCreateInputMethodInterface() as android.inputmethodservice.InputMethodService.InputMethodImpl
        ime.bindInput(InputBinding(ic, Binder(), 0, 0)); ime.startInput(ic, info)
    }
    private fun settle() {
        R.getField<Lazy<ExecutorService>>(service, "sentenceExecutor\$delegate").value.submit {}.get(5, TimeUnit.SECONDS)
        shadowOf(Looper.getMainLooper()).idle()
    }
    private fun advance(ms: Long) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms)); settle() }
    @After fun finish() { service.onDestroy() }

    private fun typeSentence() {
        field("Can we meet tmrw at teh cafe")
        service.onText(" ")
    }

    @Test fun theKeyComesAfterAPauseAndCleansUpWhatsTyped() {
        typeSentence()
        assertEquals(PopKeys.Clean.OFF, dock.keyClean)
        advance(900)
        assertEquals(PopKeys.Clean.OFF, dock.keyClean)
        advance(200)
        assertEquals(PopKeys.Clean.READY, dock.keyClean)
        assertTrue(requests.isEmpty(), "nothing is sent until the key is tapped")
        service.onCleanupKey()
        settle()
        assertEquals(listOf("Can we meet tmrw at teh cafe"), requests.toList())
        assertEquals("Can we meet tomorrow at the cafe ", edit.text.toString())
        assertEquals(PopKeys.Clean.OFF, dock.keyClean)
        // and it waits for more typing before it comes again
        advance(1500)
        assertEquals(PopKeys.Clean.OFF, dock.keyClean)
        service.onText("n")
        advance(1100)
        assertEquals(PopKeys.Clean.READY, dock.keyClean)
    }

    @Test fun typingPutsTheKeyAway() {
        typeSentence()
        advance(1100)
        assertEquals(PopKeys.Clean.READY, dock.keyClean)
        service.onText("s")
        assertEquals(PopKeys.Clean.OFF, dock.keyClean)
    }

    @Test fun textNotTypedOnTheKeyboardDoesntBringTheKey() {
        field("Can we meet tmrw at teh cafe ")
        advance(1500)
        assertEquals(PopKeys.Clean.OFF, dock.keyClean)
    }

    @Test fun noAnswerLeavesTheTextAndTheKeyComesBack() {
        completed = false
        typeSentence()
        advance(1100)
        service.onCleanupKey()
        settle()
        assertEquals("Can we meet tmrw at teh cafe ", edit.text.toString())
        assertEquals(PopKeys.Clean.OFF, dock.keyClean)
        advance(1100)
        assertEquals(PopKeys.Clean.READY, dock.keyClean)
    }

    @Test fun withTypingCleanupOnTheresNoKey() {
        Prefs.get(service).edit().putBoolean(Prefs.INSTANT_ONLY, false).commit(); settle()
        typeSentence()
        advance(1500)
        assertEquals(PopKeys.Clean.OFF, dock.keyClean)
    }
}
