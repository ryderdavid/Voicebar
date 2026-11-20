package com.ryderdavid.voicebar

import android.app.Activity
import android.os.Binder
import android.os.Looper
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputBinding
import android.view.inputmethod.InputConnection
import android.widget.EditText
import com.ryderdavid.voicebar.voice.WordLm
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.util.ReflectionHelpers
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Production typing and Android composing spans, with deterministic next-word predictions. */
@RunWith(RobolectricTestRunner::class)
class SpaceTypingFlowTest {
    private lateinit var service: VoicebarService
    private lateinit var edit: EditText
    private lateinit var dock: DockView
    private lateinit var work: ExecutorService
    private var previewEntered: CountDownLatch? = null
    private var previewRelease: CountDownLatch? = null
    private val grid = com.ryderdavid.voicebar.voice.KeyGrid(FloatArray(52).also { c ->
        for ((r, row) in listOf("qwertyuiop" to 0f, "asdfghjkl" to .5f, "zxcvbnm" to 1.5f).withIndex()) {
            for ((i, ch) in row.first.withIndex()) {
                c[2 * (ch - 'a')] = 25f + (i + row.second) * 43f
                c[2 * (ch - 'a') + 1] = 23f + r * 54f
            }
        }
    }, 38f, 46f)

    @Before fun setUp() {
        service = Robolectric.buildService(VoicebarService::class.java).create().get()
        ReflectionHelpers.getField<ExecutorService>(service, "lexicalWork").submit {}.get(10, TimeUnit.SECONDS)
        shadowOf(Looper.getMainLooper()).idle()
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        edit = EditText(activity)
        dock = DockView(activity, null)
        val root = android.widget.LinearLayout(activity).apply { addView(edit); addView(dock) }
        activity.setContentView(root)
        Prefs.get(service).edit().putBoolean(Prefs.AUTOCORRECT, true).putBoolean(Prefs.SWIPE_TYPING, false).putBoolean(Prefs.CLOUD_TYPING, false)
            .putString(Prefs.WORD_MODEL, Prefs.WORD_MODEL_FUTO).apply()
        ReflectionHelpers.setField(service, "bar", dock)
        ReflectionHelpers.setField(service, "keysOpen", true)
        work = ReflectionHelpers.getField(service, "swipeWork")
        work.submit {}.get(10, TimeUnit.SECONDS)
        shadowOf(Looper.getMainLooper()).idle()
        val model = object : WordLm {
            override val name = "space prediction test"
            override fun score(before: String, candidates: List<String>): FloatArray? {
                previewEntered?.countDown()
                previewRelease?.await(2, TimeUnit.SECONDS)
                return null
            }
            override fun predict(before: String, n: Int): List<Pair<String, Float>> = when (before) {
                "", " ", "\n" -> listOf("system" to -1f)
                "hello " -> listOf("world" to -1f, "there" to -2f)
                "hello world " -> listOf("again" to -1f)
                else -> emptyList()
            }
            override fun close() {}
        }
        ReflectionHelpers.setField(service, "wordLm", model)
        ReflectionHelpers.setField(service, "wordLmKind", Prefs.WORD_MODEL_FUTO)
        ReflectionHelpers.setField(service, "wordLmReady", Prefs.WORD_MODEL_FUTO)
        ReflectionHelpers.setField(service, "cachedModelWanted", Prefs.WORD_MODEL_FUTO)
        field(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_DONE)
    }

    private fun field(type: Int, options: Int, initial: String = "") {
        edit.inputType = type
        edit.imeOptions = options
        edit.setText(initial)
        edit.setSelection(edit.length())
        val info = EditorInfo().apply {
            inputType = type; imeOptions = options; packageName = "voicebar.search.test"; fieldId = 1
            initialSelStart = initial.length; initialSelEnd = initial.length
        }
        val ic = edit.onCreateInputConnection(info)!!
        // Use the real framework entry points, not a replacement correction implementation.
        val ime = service.onCreateInputMethodInterface() as android.inputmethodservice.InputMethodService.InputMethodImpl
        ime.bindInput(InputBinding(ic, Binder(), 0, 0))
        ime.startInput(ic, info)
        assertTrue(service.currentInputConnection != null)
    }

    private fun type(s: String) {
        s.forEach { ch ->
            if (ch.isLetter()) {
                val i = ch.lowercaseChar() - 'a'
                service.onLetterTap(com.ryderdavid.voicebar.voice.Tap(grid.centers[2*i], grid.centers[2*i+1]), grid)
            }
            service.onText(ch.toString())
        }
    }
    private fun update() = ReflectionHelpers.callInstanceMethod<Unit>(service, "updateKeys")
    private fun settle() {
        work.submit {}.get(3, TimeUnit.SECONDS)
        shadowOf(Looper.getMainLooper()).idle()
    }
    private fun highlighted() = edit.text.getSpans(0, edit.length(), android.text.style.BackgroundColorSpan::class.java).isNotEmpty()

    @After fun tearDown() { previewRelease?.countDown(); service.onDestroy(); work.shutdownNow() }

    @Test fun blankEditorsNeverShowModelRolePredictionsOrAcceptThemOnSpace() {
        for (blank in listOf("", " ", "\n")) {
            field(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_DONE, blank)
            update(); settle(); update()
            assertTrue(dock.keySuggestions.isEmpty())
            type(" "); settle()
            assertEquals(blank + " ", edit.text.toString())
        }
        field(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_DONE)
        type("hello "); settle()
        assertEquals("world", dock.keySuggestions.first())
        field(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_DONE)
        update(); settle(); update()
        assertTrue(dock.keySuggestions.isEmpty(), "new blank editor clears old predictions")
    }

    @Test fun typoStaysPlainAndSpaceAcceptsTheDisplayedCenterThenBackspaceUndoes() {
        type("teh"); settle()
        assertEquals("teh", edit.text.toString())
        assertEquals("the", dock.keySuggestions.first())
        assertTrue(dock.keyCorrectionPending)
        assertFalse(highlighted(), "the word under the fingers stays ordinary editor text")
        type(" ")
        assertEquals("the ", edit.text.toString())
        assertFalse(highlighted())
        service.onKey(Bar.Key.DELETE, false)
        assertEquals("teh", edit.text.toString())
        update()
        assertFalse(dock.keyCorrectionPending, "undo teaches the detector to keep the original")
    }

    @Test fun completingAnotherLetterDoesNotReplaceThePreviewedWord() {
        type("teh")
        assertFalse(highlighted())
        type("x")
        assertEquals("tehx", edit.text.toString())
    }

    @Test fun contractionsUseTheSameVisibleCenterWithoutHighlightingTheLiveWord() {
        type("dont")
        assertEquals("don't", dock.keySuggestions.first())
        assertFalse(highlighted())
        type(" ")
        assertEquals("don't ", edit.text.toString())
    }

    @Test fun twoQuickSpacesAfterAWordTypeAPeriodNotTheNextPrediction() {
        type("hello "); settle()
        assertEquals("world", dock.keySuggestions.first())
        type(" ")
        assertEquals("hello. ", edit.text.toString(), "the prediction is a flick right on space, not a second space")
        // with no prediction too
        field(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_DONE)
        type("zebra  ")
        assertEquals("zebra. ", edit.text.toString())
    }

    @Test fun runTogetherWordsAreSplitOnSpaceAndBackspacePutsThemBack() {
        type("thetyped ")
        assertEquals("the typed ", edit.text.toString(), "a missed space")
        field(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_DONE)
        type("thebtyped")
        assertEquals("the typed", dock.keySuggestions.first(), "offered in the center like any fix")
        type(" ")
        assertEquals("the typed ", edit.text.toString())
        service.onKey(Bar.Key.DELETE, false)
        assertEquals("thebtyped", edit.text.toString())
        field(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_DONE)
        type("into ")
        assertEquals("into ", edit.text.toString())
    }

    @Test fun aWordBrokenByAStraySpaceIsJoinedOnTheNextSpace() {
        type("ig noring ")
        assertEquals("ignoring ", edit.text.toString())
        field(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_DONE)
        type("ig oring ")
        assertEquals("ignoring ", edit.text.toString(), "the space where n went")
        field(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_DONE)
        type("a part ")
        assertEquals("a part ", edit.text.toString(), "two words stay two words")
        field(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_DONE)
        type("ig noring ")
        service.onKey(Bar.Key.DELETE, false)
        assertEquals("ig noring", edit.text.toString(), "⌫ puts both pieces back")
    }

    @Test fun spaceSlipsAreLeftWithAutocorrectOffAndInPasswords() {
        Prefs.get(service).edit().putBoolean(Prefs.AUTOCORRECT, false).apply()
        field(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_DONE)
        type("thebtyped ")
        assertEquals("thebtyped ", edit.text.toString())
        Prefs.get(service).edit().putBoolean(Prefs.AUTOCORRECT, true).apply()
        field(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD, EditorInfo.IME_ACTION_DONE)
        type("thebtyped ")
        assertEquals("thebtyped ", edit.text.toString())
    }

    @Test fun aSlowSecondSpaceIsJustASpace() {
        type("zebra ")
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(600))
        type(" ")
        assertEquals("zebra  ", edit.text.toString())
    }

    @Test fun disabledAndSensitiveFieldsKeepLiteralInput() {
        for (kind in listOf(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)) {
            field(kind, EditorInfo.IME_ACTION_DONE)
            type("teh ")
            assertEquals("teh ", edit.text.toString())
            assertFalse(highlighted())
            assertTrue(dock.keySuggestions.isEmpty())
        }
        field(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_DONE)
        Prefs.get(service).edit().putBoolean(Prefs.AUTOCORRECT, false).apply()
        type("teh ")
        assertEquals("teh ", edit.text.toString())
        assertFalse(highlighted())
        // with autocorrect off, a second space after a predicted word puts no prediction in
        field(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_DONE)
        type("hello "); settle(); shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(600)); type(" ")
        assertEquals("hello  ", edit.text.toString())
        // and a password field never turns two spaces into a period
        field(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD, EditorInfo.IME_ACTION_DONE)
        type("ab  ")
        assertEquals("ab  ", edit.text.toString())
    }

    @Test fun movingIntoAWordOrSelectingTextClearsPreviewWithoutEditing() {
        type("teh"); assertFalse(highlighted())
        edit.setSelection(1); service.onUpdateSelection(3, 3, 1, 1, -1, -1); update()
        assertFalse(dock.keyCorrectionPending)
        assertFalse(highlighted())
        assertEquals("teh", edit.text.toString())
        edit.setSelection(0, 3); service.onUpdateSelection(1, 1, 0, 3, -1, -1); update()
        assertFalse(dock.keyCorrectionPending)
        type(" ")
        assertEquals(" ", edit.text.toString())
    }

    @Test fun latePreviewDoesNotCrossInputSessions() {
        type("teh")
        field(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_DONE, "hello ")
        settle(); update(); settle()
        assertEquals("hello ", edit.text.toString())
        assertFalse(highlighted())
        assertEquals("world", dock.keySuggestions.first())
    }

    @Test fun aTwoEditLocalFixCanLandAfterSpaceAndUndoRestoresTheWord() {
        type("resolnse")
        assertFalse(dock.keyCorrectionPending)
        service.onSpacePressed()
        type(" ")
        service.onSpaceReleased()
        assertEquals("resolnse ", edit.text.toString(), "space commits before the background result")
        ReflectionHelpers.getField<ExecutorService>(service, "lexicalWork").submit {}.get(3, TimeUnit.SECONDS)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("response ", edit.text.toString())
        service.onKey(Bar.Key.DELETE, false)
        assertEquals("resolnse", edit.text.toString())
    }

    @Test fun aLateLocalFixLeavesNewTypingAndAReplacementFieldAlone() {
        val lexicon = com.ryderdavid.voicebar.voice.WordSuggester(listOf("response"))
        ReflectionHelpers.setField(service, "suggester", lexicon)
        val worker = ReflectionHelpers.getField<ExecutorService>(service, "lexicalWork")
        for (newField in listOf(false, true)) {
            field(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_DONE)
            val release = CountDownLatch(1)
            worker.submit { release.await(3, TimeUnit.SECONDS) }
            type("resolnse ")
            if (newField) field(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_DONE, "resolnse ")
            else type("n")
            release.countDown()
            worker.submit {}.get(3, TimeUnit.SECONDS)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(if (newField) "resolnse " else "resolnse n", edit.text.toString())
        }
    }

    @Test fun obsoleteSingleWordCheckCannotCompeteWithSentenceChecking() {
        type("were teh")
        assertFalse(highlighted())
        val pending = com.ryderdavid.voicebar.voice.NextWordCheck.Pending("were", "")
        ReflectionHelpers.callInstanceMethod<Unit>(service, "changeForNext",
            ReflectionHelpers.ClassParameter.from(com.ryderdavid.voicebar.voice.NextWordCheck.Pending::class.java, pending),
            ReflectionHelpers.ClassParameter.from(String::class.java, "teh"),
            ReflectionHelpers.ClassParameter.from(String::class.java, "we're"),
            ReflectionHelpers.ClassParameter.from(Long::class.javaPrimitiveType, ReflectionHelpers.getField<Long>(service, "typingSession")),
            ReflectionHelpers.ClassParameter.from(Boolean::class.javaPrimitiveType, false))
        assertEquals("were teh", edit.text.toString())
        assertFalse(highlighted())
    }

    @Test fun aSlowPreviewCannotOverwriteNewTypingOrTheWordAlreadyAccepted() {
        for (next in listOf("x", " ")) {
            field(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_DONE)
            previewEntered = CountDownLatch(1); previewRelease = CountDownLatch(1)
            type("teh")
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(120))
            assertTrue(previewEntered!!.await(2, TimeUnit.SECONDS))
            type(next)
            previewRelease!!.countDown(); settle()
            assertEquals(if (next == "x") "tehx" else "the ", edit.text.toString())
            assertFalse(dock.keyCorrectionPending)
            assertFalse(highlighted())
        }
    }
}
