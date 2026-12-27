package com.ryderdavid.voicebar

import android.app.Activity
import android.app.Notification
import android.os.Binder
import android.os.Bundle
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputBinding
import android.widget.EditText
import com.ryderdavid.voicebar.extensions.Extensions
import com.ryderdavid.voicebar.extensions.Manifest
import com.ryderdavid.voicebar.extensions.PasscodeListener
import com.ryderdavid.voicebar.extensions.Passcodes
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.util.ReflectionHelpers
import java.time.Duration
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** voicebar-f11u: a caught code offered in real boxes and typed with a tap. */
@RunWith(RobolectricTestRunner::class)
class PasscodeFlowTest {
    private lateinit var service: VoicebarService
    private lateinit var boxes: List<EditText>
    private lateinit var dock: DockView
    private lateinit var ext: Extensions

    @Before fun setUp() {
        Extensions.reset(); Passcodes.clear()
        service = Robolectric.buildService(VoicebarService::class.java).create().get()
        ReflectionHelpers.getField<ExecutorService>(service, "lexicalWork").submit {}.get(10, TimeUnit.SECONDS)
        idle()
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        boxes = List(6) { EditText(activity) }
        dock = DockView(activity, null)
        activity.setContentView(android.widget.LinearLayout(activity).apply { boxes.forEach(::addView); addView(dock) })
        ReflectionHelpers.setField(service, "bar", dock)
        ReflectionHelpers.setField(service, "keysOpen", true)
        ext = Extensions.of(service)
        ext.setEnabled(Manifest.PASSCODES, true)
    }

    @After fun tearDown() { service.onDestroy(); Passcodes.clear() }

    private fun idle(ms: Long = 0) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private fun field(pkg: String = SHOP, type: Int = InputType.TYPE_CLASS_NUMBER, hint: String? = null, box: Int = 0, initial: String = "") {
        val edit = boxes[box]
        edit.inputType = type; edit.setText(initial); edit.setSelection(edit.length())
        val info = EditorInfo().apply {
            inputType = type; packageName = pkg; fieldId = 7 + box; hintText = hint
            initialSelStart = initial.length; initialSelEnd = initial.length
        }
        val ic = edit.onCreateInputConnection(info)!!
        val ime = service.onCreateInputMethodInterface() as android.inputmethodservice.InputMethodService.InputMethodImpl
        ime.bindInput(InputBinding(ic, Binder(), 0, 0))
        ime.startInput(ic, info)
        ReflectionHelpers.callInstanceMethod<Unit>(service, "updateKeys")
    }

    private fun arrive(code: String = "482913", age: Long = 0) {
        Passcodes.add(Passcodes.Code(code, TEXTS, "Messages", System.currentTimeMillis() - age)); idle()
    }

    private fun offered() = dock.keyStripChoices.filter { it.role == StripChoice.Role.EXTENSION }.map { it.label to it.text }
    private fun tap() { service.onStripChoice(dock.keyStripChoices.first { it.role == StripChoice.Role.EXTENSION }) }

    @Test fun aCodeArrivingShowsAndATapTypesItOnce() {
        field()
        assertEquals(emptyList(), offered())
        arrive()
        assertEquals(listOf<Pair<String?, String>>("Messages" to "482913"), offered())
        tap(); idle(1000)
        assertEquals("482913", boxes[0].text.toString())
        field(box = 1)
        assertEquals(emptyList(), offered(), "gone once typed")
        arrive()
        assertEquals(emptyList(), offered(), "the same notification posted again doesn't bring it back")
        assertNull(service.getSystemService(android.content.ClipboardManager::class.java).primaryClip, "never on the clipboard")
    }

    @Test fun aBoxPerDigitFillsInOrder() {
        for (i in 0..4) boxes[i].addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable) { if (s.length == 1) boxes[i].post { field(box = i + 1) } }
            override fun beforeTextChanged(s: CharSequence, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence, a: Int, b: Int, c: Int) {}
        })
        arrive(); field()
        tap(); idle(1000)
        assertEquals(listOf("4", "8", "2", "9", "1", "3"), boxes.map { it.text.toString() })
    }

    @Test fun whereItIsOffered() {
        arrive()
        field(type = InputType.TYPE_CLASS_TEXT); assertEquals(1, offered().size, "a plain text box")
        field(type = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD); assertEquals(1, offered().size)
        field(initial = "48"); assertEquals(1, offered().size, "its start is typed")
        tap(); idle(1000)
        assertEquals("482913", boxes[0].text.toString())
        arrive("771204")
        field(initial = "12"); assertEquals(0, offered().size, "something else is typed")
        field(pkg = TEXTS, type = InputType.TYPE_CLASS_TEXT); assertEquals(0, offered().size, "where it came from")
        field(pkg = "com.whatsapp", type = InputType.TYPE_CLASS_TEXT, hint = "Message"); assertEquals(0, offered().size)
        field(pkg = "com.whatsapp", hint = "Verification code"); assertEquals(1, offered().size, "a chat app's own sign-in")
        ext.setEnabled(Manifest.PASSCODES, false)
        field(); assertEquals(0, offered().size, "off")
        assertNull(Passcodes.newest(), "switching it off forgets the codes")
    }

    @Test fun codesRunOutAndSpaceNeverTypesThem() {
        assertFalse(Passcodes.add(Passcodes.Code("111111", TEXTS, "Messages", System.currentTimeMillis() - Passcodes.KEEP_MS)))
        arrive(age = Passcodes.KEEP_MS - 60_000)
        assertNull(Passcodes.newest(System.currentTimeMillis() + 61_000))
        arrive("771204")
        field(type = InputType.TYPE_CLASS_TEXT)
        service.onSpacePressed(); service.onText(" ")
        assertEquals(" ", boxes[0].text.toString())
    }

    @Test fun aKeyPressStopsTheTyping() {
        arrive(); field()
        tap()
        service.onText("7"); idle(1000)
        assertEquals("47", boxes[0].text.toString())
    }

    @Test fun codesNeverReachTheLog() {
        arrive(); field(); tap(); idle(1000)
        assertTrue("passcodes" in AppLog.text())
        assertFalse("482913" in AppLog.text())
        assertFalse("482913" in Passcodes.Code("482913", TEXTS, "Messages", 0).toString())
    }

    @Test fun onlyTheNewestMessageOfAConversationIsRead() {
        fun message(text: String, at: Long) = Bundle().apply { putCharSequence("text", text); putLong("time", at) }
        val extras = Bundle().apply {
            putCharSequence(Notification.EXTRA_TITLE, "Example")
            putParcelableArray(Notification.EXTRA_MESSAGES, arrayOf(message("Your code is 111111", 1000), message("See you soon", 2000)))
        }
        assertEquals("See you soon" to 2000L, PasscodeListener.read(extras, 5000))
    }

    private companion object {
        const val SHOP = "com.example.shop"
        const val TEXTS = "com.google.android.apps.messaging"
    }
}
