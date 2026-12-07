package com.ryderdavid.voicebar

import android.app.Activity
import android.os.Binder
import android.os.Looper
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputBinding
import android.widget.EditText
import com.ryderdavid.voicebar.extensions.Extensions
import com.ryderdavid.voicebar.extensions.Lookups
import com.ryderdavid.voicebar.extensions.Offers
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.util.ReflectionHelpers
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** An extension's suggestion in real boxes: shown, waited for, tapped in, kept (openspec/changes/extensions). */
@RunWith(RobolectricTestRunner::class)
class ExtensionFlowTest {
    private lateinit var service: VoicebarService
    private lateinit var edit: EditText
    private lateinit var dock: DockView
    private lateinit var ext: Extensions
    private var reply: String? = "doordash.com"
    private var asks = 0

    @Before fun setUp() {
        Extensions.reset()
        service = Robolectric.buildService(VoicebarService::class.java).create().get()
        ReflectionHelpers.getField<ExecutorService>(service, "lexicalWork").submit {}.get(10, TimeUnit.SECONDS)
        shadowOf(Looper.getMainLooper()).idle()
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        edit = EditText(activity)
        dock = DockView(activity, null)
        activity.setContentView(android.widget.LinearLayout(activity).apply { addView(edit); addView(dock) })
        Prefs.get(service).edit().putBoolean(Prefs.SWIPE_TYPING, false).putBoolean(Prefs.CLOUD_TYPING, false).apply()
        ReflectionHelpers.setField(service, "bar", dock)
        ReflectionHelpers.setField(service, "keysOpen", true)
        ext = Extensions.of(service)
        ext.setEnabled(EMAIL, true)
        ext.setSetting(EMAIL, "domain", "ryderdavid.com")
        val main = android.os.Handler(Looper.getMainLooper())
        val lookups = Lookups(ext, { _, _ -> asks++; reply }, onAnswer = {
            main.post { ReflectionHelpers.setField(service, "lastKeyState", null); update() }
        })
        ReflectionHelpers.setField(service, "extensionLookups\$delegate", lazyOf(lookups))
        ReflectionHelpers.setField(service, "extensionOffers\$delegate", lazyOf(Offers(ext, lookups)))
    }

    @After fun tearDown() { service.onDestroy() }

    private fun field(pkg: String, type: Int, hint: String? = null, initial: String = "") {
        edit.inputType = type
        edit.hint = hint
        edit.setText(initial)
        edit.setSelection(edit.length())
        val info = EditorInfo().apply {
            inputType = type; packageName = pkg; fieldId = 7; hintText = hint
            initialSelStart = initial.length; initialSelEnd = initial.length
        }
        val ic = edit.onCreateInputConnection(info)!!
        val ime = service.onCreateInputMethodInterface() as android.inputmethodservice.InputMethodService.InputMethodImpl
        ime.bindInput(InputBinding(ic, Binder(), 0, 0))
        ime.startInput(ic, info)
    }

    private fun update() = ReflectionHelpers.callInstanceMethod<Unit>(service, "updateKeys")

    /** Waits for the lookup's answer to come back to the main thread. */
    private fun settle() {
        val deadline = System.currentTimeMillis() + 2000
        while (ext.answer(EMAIL, "company", DOORDASH) == null && reply != null && System.currentTimeMillis() < deadline) Thread.sleep(10)
        Thread.sleep(20)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun strip() = dock.keyStripChoices.map { it.text to it.role }

    @Test fun anEmailBoxOffersTheAddressAndATapPutsItIn() {
        field(DOORDASH, EMAIL_TYPE)
        update()
        assertEquals(emptyList(), strip(), "nothing while Luna is asked")
        settle()
        assertEquals(listOf("com.doordash@ryderdavid.com" to StripChoice.Role.EXTENSION), strip())
        service.onStripChoice(dock.keyStripChoices.single())
        assertEquals("com.doordash@ryderdavid.com", edit.text.toString())
        val clip = service.getSystemService(android.content.ClipboardManager::class.java).primaryClip
        assertEquals("com.doordash@ryderdavid.com", clip?.getItemAt(0)?.text?.toString(), "copied for the password manager")
        assertTrue(ext.answer(EMAIL, "company", DOORDASH)!!.locked)
        assertEquals(emptyList(), strip(), "nothing more to offer once it's in")
        assertEquals(1, asks)
    }

    @Test fun typingTheStartKeepsItAndATapReplacesWhatWasTyped() {
        field(DOORDASH, EMAIL_TYPE)
        update(); settle()
        service.onText("C"); service.onText("o")
        assertEquals(listOf("com.doordash@ryderdavid.com"), strip().map { it.first })
        service.onStripChoice(dock.keyStripChoices.single())
        assertEquals("com.doordash@ryderdavid.com", edit.text.toString())
        service.onText("x")
        field(DOORDASH, EMAIL_TYPE, initial = "someone@")
        update()
        assertEquals(emptyList(), strip(), "other text: no offer")
    }

    @Test fun spaceNeverPutsItIn() {
        field(DOORDASH, EMAIL_TYPE)
        update(); settle()
        service.onSpacePressed()
        service.onText(" ")
        assertEquals(" ", edit.text.toString())
    }

    @Test fun usernameBoxesYesPasswordsAndOtherBoxesNo() {
        field(DOORDASH, InputType.TYPE_CLASS_TEXT, hint = "Username")
        update(); settle()
        assertEquals(listOf("com.doordash@ryderdavid.com"), strip().map { it.first })
        field(DOORDASH, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD, hint = "Email")
        update()
        assertTrue(strip().none { it.second == StripChoice.Role.EXTENSION })
        field(DOORDASH, InputType.TYPE_CLASS_TEXT, hint = "Message")
        update()
        assertTrue(strip().none { it.second == StripChoice.Role.EXTENSION })
    }

    @Test fun offOrUnsetOffersNothingAndNoAnswerUsesTheAppId() {
        ext.setSetting(EMAIL, "domain", "")
        field(DOORDASH, EMAIL_TYPE)
        update(); settle()
        assertEquals(emptyList(), strip())
        ext.setSetting(EMAIL, "domain", "ryderdavid.com")
        ext.setEnabled(EMAIL, false)
        update()
        assertEquals(emptyList(), strip())
        ext.setEnabled(EMAIL, true)
        reply = null
        field("com.example.thing", EMAIL_TYPE)
        update()
        Thread.sleep(100); shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf("com.example@ryderdavid.com"), strip().map { it.first })
    }

    private companion object {
        const val EMAIL = "reverse-domain-email"
        const val DOORDASH = "com.dd.doordash"
        const val EMAIL_TYPE = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
    }
}
