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

/** Exercise the production IME's actual typing, delayed edit, field gate, and Backspace path. */
@RunWith(RobolectricTestRunner::class)
class SearchTypingFlowTest {
    private lateinit var service: VoicebarService
    private lateinit var edit: EditText
    private lateinit var dock: DockView
    private lateinit var work: ExecutorService
    private var calls = 0
    private var entered: CountDownLatch? = null
    private var release: CountDownLatch? = null
    private val searchType = 0x2a0001

    @Before fun setUp() {
        service = Robolectric.buildService(VoicebarService::class.java).create().get()
        ReflectionHelpers.getField<ExecutorService>(service, "lexicalWork").submit {}.get(10, TimeUnit.SECONDS)
        shadowOf(Looper.getMainLooper()).idle()
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        edit = EditText(activity)
        dock = DockView(activity, null)
        val root = android.widget.LinearLayout(activity).apply { addView(edit); addView(dock) }
        activity.setContentView(root)
        Prefs.get(service).edit().putBoolean(Prefs.AUTOCORRECT, true).putBoolean(Prefs.INSTANT_ONLY, false).putBoolean(Prefs.SWIPE_TYPING, false)
            .putString(Prefs.WORD_MODEL, Prefs.WORD_MODEL_FUTO).apply()
        ReflectionHelpers.setField(service, "bar", dock)
        ReflectionHelpers.setField(service, "keysOpen", true)
        work = ReflectionHelpers.getField(service, "swipeWork")
        shadowOf(Looper.getMainLooper()).idle() // the settings above reach the service, which queues a load of the real model
        val model = object : WordLm {
            override val name = "deterministic field-policy probe"
            override fun score(before: String, candidates: List<String>): FloatArray {
                calls++
                entered?.countDown()
                release?.await(2, TimeUnit.SECONDS)
                return FloatArray(candidates.size) { if (before.lowercase().endsWith("we're ")) -1f else -8f }
            }
            override fun close() {}
        }
        // on the worker these belong to, so behind that load: finishing later, it would put its own model over this one
        work.submit {
            ReflectionHelpers.setField(service, "wordLm", model)
            ReflectionHelpers.setField(service, "wordLmKind", Prefs.WORD_MODEL_FUTO)
            ReflectionHelpers.setField(service, "wordLmReady", Prefs.WORD_MODEL_FUTO)
            ReflectionHelpers.setField(service, "cachedModelWanted", Prefs.WORD_MODEL_FUTO)
        }.get(10, TimeUnit.SECONDS)
        shadowOf(Looper.getMainLooper()).idle()
        field(searchType, EditorInfo.IME_ACTION_SEARCH)
    }

    private fun field(type: Int, options: Int, initial: String = "") {
        edit.inputType = type
        edit.imeOptions = options
        edit.setText(initial)
        edit.setSelection(edit.length())
        val info = EditorInfo().apply {
            inputType = type; imeOptions = options; packageName = "voicebar.search.test"; fieldId = 1
        }
        val ic = edit.onCreateInputConnection(info)!!
        // Use the real framework entry points, not a replacement correction implementation.
        val ime = service.onCreateInputMethodInterface() as android.inputmethodservice.InputMethodService.InputMethodImpl
        ime.bindInput(InputBinding(ic, Binder(), 0, 0))
        ime.startInput(ic, info)
        assertTrue(service.currentInputConnection != null)
    }

    private fun type(s: String) { s.forEach { service.onText(it.toString()) } }
    private fun settle() {
        work.submit {}.get(3, TimeUnit.SECONDS)
        shadowOf(Looper.getMainLooper()).idle()
    }

    @After fun tearDown() { release?.countDown(); work.shutdownNow(); service.onDestroy() }

    @Test fun noSuggestionsSearchCorrectsWithoutShowingOrLearningAndBackspaceUndoes() {
        type("were going "); settle()
        assertEquals("we're going ", edit.text.toString())
        assertTrue(dock.keySuggestions.isEmpty())
        assertEquals(null, dock.keyOffer)
        val learned = ReflectionHelpers.getField<com.ryderdavid.voicebar.voice.WordSuggester>(service, "suggester").save()
        assertFalse(org.json.JSONObject(learned).has("were"))
        assertFalse(org.json.JSONObject(learned).has("going"))
        service.onKey(Bar.Key.DELETE, false)
        assertEquals("were going ", edit.text.toString())
    }

    /**
     * voicebar-u77: Gemini's composer says TYPE_TEXT_FLAG_NO_SUGGESTIONS (as do web forms with
     * spellcheck off). The strip still offers words, as Gboard's does; nothing is replaced by
     * itself, two spaces stay two spaces, and nothing typed there is learned.
     */
    @Test fun noSuggestionsChatFieldShowsTheStripWithoutCorrectingOrLearning() {
        val gemini = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or 0x200000
        field(gemini, EditorInfo.IME_FLAG_NO_ENTER_ACTION or EditorInfo.IME_FLAG_NO_FULLSCREEN)
        type("hel"); settle()
        val shown = dock.keyStripChoices.filterNot { it.shortcut }.map { it.text }
        assertTrue(shown.isNotEmpty(), "the strip offers words in a NO_SUGGESTIONS field")
        assertTrue(shown.all { it.startsWith("hel", ignoreCase = true) }, "completions of what's typed: $shown")
        type("lo teh "); settle()
        assertEquals("hello teh ", edit.text.toString(), "no automatic replacement")
        type(" "); settle()
        assertEquals("hello teh  ", edit.text.toString(), "no double-space period")
        val learned = ReflectionHelpers.getField<com.ryderdavid.voicebar.voice.WordSuggester>(service, "suggester").save()
        assertFalse(org.json.JSONObject(learned).has("teh"))
        assertEquals(0, calls)
    }

    @Test fun literalAndFlaggedNonSearchFieldsDoNotEnterTheModel() {
        for ((value, type, action) in listOf(
            Triple("were going site:example.com ", searchType, EditorInfo.IME_ACTION_SEARCH),
            Triple("\"were going\" ", searchType, EditorInfo.IME_ACTION_SEARCH),
            Triple("were going ", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI, EditorInfo.IME_ACTION_GO),
            Triple("were going ", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD, EditorInfo.IME_ACTION_SEARCH),
            Triple("were going ", searchType, EditorInfo.IME_ACTION_DONE),
        )) {
            // The literal suffix is already present while editing at its start.
            field(type, action, value)
            edit.setSelection(0)
            type("were going "); settle()
            assertEquals("were going $value", edit.text.toString())
        }
        assertEquals(0, calls)
    }

    @Test fun autocorrectOffBlocksTypedRechecksEvenWithSwipeEnabled() {
        Prefs.get(service).edit().putBoolean(Prefs.AUTOCORRECT, false).putBoolean(Prefs.SWIPE_TYPING, true).apply()
        for (action in listOf(EditorInfo.IME_ACTION_SEARCH, EditorInfo.IME_ACTION_SEND)) {
            field(if (action == EditorInfo.IME_ACTION_SEARCH) searchType else InputType.TYPE_CLASS_TEXT, action)
            type("were going "); settle()
            assertEquals("were going ", edit.text.toString())
            type("i dont "); settle()
            assertEquals("were going i dont ", edit.text.toString())
        }
        assertEquals(0, calls)
    }

    @Test fun delayedCheckPreservesNewTypingButRejectsOperatorsAndDifferentFields() {
        for (late in listOf("to the store", "to the sto", "site:example.com", "new field", "autocorrect off")) {
            field(searchType, EditorInfo.IME_ACTION_SEARCH)
            entered = CountDownLatch(1); release = CountDownLatch(1)
            type("were going ")
            assertTrue(entered!!.await(2, TimeUnit.SECONDS))
            when (late) {
                "new field" -> field(searchType, EditorInfo.IME_ACTION_SEARCH, "were going ")
                "autocorrect off" -> Prefs.get(service).edit().putBoolean(Prefs.AUTOCORRECT, false).apply()
                else -> type(late)
            }
            release!!.countDown(); settle()
            val want = when (late) {
                "to the store" -> "we're going to the store"
                "to the sto" -> "we're going to the sto"
                "new field" -> "were going "
                "autocorrect off" -> "were going "
                else -> "were going $late"
            }
            assertEquals(want, edit.text.toString())
        }
    }
}
