package com.ryderdavid.voicebar

import android.app.Activity
import android.os.Binder
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.text.style.BackgroundColorSpan
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputBinding
import android.widget.EditText
import com.ryderdavid.voicebar.voice.TypingSentenceModel
import com.ryderdavid.voicebar.voice.WordSuggester
import org.junit.Test
import org.junit.Before
import org.junit.After
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.util.ReflectionHelpers as R
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit
import kotlin.test.*

@RunWith(RobolectricTestRunner::class)
class ContextTypingFlowTest {
    private lateinit var service: VoicebarService
    private lateinit var edit: EditText
    private var entered: CountDownLatch? = null
    private var release: CountDownLatch? = null
    private var clean: (String) -> String = { it.replace("your should", "you should").replace("Worm", "Work") }
    private var available = true
    private var completed = true
    private val requests = CopyOnWriteArrayList<String>()
    private val contexts = CopyOnWriteArrayList<String>()
    private val phrases = CopyOnWriteArrayList<String>()
    private var phraseReply: String? = null
    private var phraseEntered: CountDownLatch? = null
    private var phraseRelease: CountDownLatch? = null

    @Before fun setup() {
        service = Robolectric.buildService(VoicebarService::class.java).create().get()
        R.getField<ExecutorService>(service, "lexicalWork").submit {}.get(10, TimeUnit.SECONDS)
        shadowOf(Looper.getMainLooper()).idle()
        Prefs.get(service).edit().putBoolean(Prefs.AUTOCORRECT, true).putBoolean(Prefs.INSTANT_ONLY, false).putBoolean(Prefs.CLOUD_TYPING, true)
            .putString(Prefs.WORD_MODEL, Prefs.WORD_MODEL_FUTO).commit()
        shadowOf(Looper.getMainLooper()).idle()
        R.getField<ExecutorService>(service, "swipeWork").submit {}.get(10, TimeUnit.SECONDS)
        R.setField(service, "cachedModelWanted", Prefs.WORD_MODEL_FUTO)
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        edit = EditText(activity)
        val dock = DockView(activity, null)
        activity.setContentView(android.widget.LinearLayout(activity).apply { addView(edit); addView(dock) })
        R.setField(service, "bar", dock)
        R.setField(service, "keysOpen", true)
        R.setField(service, "sentenceModel", object : TypingSentenceModel {
            override fun available(context: android.content.Context) = available
            override fun remote(context: android.content.Context) = true
            override fun check(context: android.content.Context, text: String, preserved: Collection<String>, before: String, active: () -> Boolean): TypingSentenceModel.Reply {
                assertNotEquals(Looper.getMainLooper().thread, Thread.currentThread())
                requests += text; contexts += before
                entered?.countDown(); release?.await(4, TimeUnit.SECONDS)
                return TypingSentenceModel.Reply("<text>${clean(text)}</text>", completed)
            }
        })
        R.setField(service, "phraseModel", object : TypingSentenceModel {
            override fun available(context: android.content.Context) = phraseReply != null
            override fun remote(context: android.content.Context) = true
            override fun check(context: android.content.Context, text: String, preserved: Collection<String>, before: String, active: () -> Boolean): TypingSentenceModel.Reply {
                assertEquals("", before, "short phrase requests do not include earlier text")
                phrases += text
                phraseEntered?.countDown(); phraseRelease?.await(4, TimeUnit.SECONDS)
                return TypingSentenceModel.Reply(phraseReply, true)
            }
        })
        field("")
    }
    private fun field(text: String, type: Int = InputType.TYPE_CLASS_TEXT, options: Int = EditorInfo.IME_ACTION_DONE) {
        edit.inputType = type; edit.imeOptions = options; edit.setText(text); edit.setSelection(text.length)
        edit.requestFocus()
        val info = EditorInfo().apply { inputType = type; imeOptions = options; packageName = "cleanup.test"; fieldId = 1; initialSelStart = text.length; initialSelEnd = text.length }
        // Robolectric has no system IME-to-ViewRoot key-event dispatch; route those events to
        // the focused editor while all text/composing operations use its real connection.
        val ic = object : android.view.inputmethod.InputConnectionWrapper(edit.onCreateInputConnection(info)!!, false) {
            override fun sendKeyEvent(event: android.view.KeyEvent) = edit.dispatchKeyEvent(event)
        }
        val ime = service.onCreateInputMethodInterface() as android.inputmethodservice.InputMethodService.InputMethodImpl
        ime.bindInput(InputBinding(ic, Binder(), 0, 0)); ime.startInput(ic, info)
        R.setField(service, "lastCleanupInputAt", SystemClock.uptimeMillis())
    }
    private fun check() {
        R.setField(service, "lastCleanupInputAt", SystemClock.uptimeMillis() - 2000)
        R.callInstanceMethod<Unit>(service, "checkTypingContext")
    }
    private fun settle() {
        R.getField<Lazy<ExecutorService>>(service, "sentenceExecutor\$delegate").value.submit {}.get(5, TimeUnit.SECONDS)
        shadowOf(Looper.getMainLooper()).idle()
    }
    private fun advance(ms: Long) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms)); settle() }
    @After fun finish() { release?.countDown(); phraseRelease?.countDown(); service.onDestroy() }

    /** voicebar-hbj: with "Correct only as you type", no phrase or sentence check runs, even after the pause. */
    @Test fun instantOnlyNeverAsksThePhraseOrSentenceCheck() {
        Prefs.get(service).edit().putBoolean(Prefs.INSTANT_ONLY, true).commit(); settle()
        phraseReply = """{"from":"your","to":"you"}"""
        field("I think maybe later today your should try now")
        service.onText(" ")
        advance(2500); check(); settle()
        assertTrue(phrases.isEmpty()); assertTrue(requests.isEmpty())
        assertEquals("I think maybe later today your should try now ", edit.text.toString())
    }

    @Test fun quickPhraseRunsBeforeTheSentenceAndSendsOnlyTheSuffix() {
        phraseReply = """{"from":"your","to":"you"}"""
        field("I think maybe later today your should try now")
        service.onText(" ")
        advance(399); assertTrue(phrases.isEmpty()); assertTrue(requests.isEmpty())
        advance(1)
        assertEquals(listOf("later today your should try now"), phrases.toList())
        assertEquals("I think maybe later today you should try now ", edit.text.toString())
        assertTrue(requests.isEmpty())
        advance(1600)
        assertEquals(listOf("I think maybe later today you should try now"), requests.toList())
        assertEquals(1, phrases.size)
    }

    @Test fun phraseUndoIsPreservedWhenTheSentenceModelWouldReapplyIt() {
        phraseReply = """{"from":"your","to":"you"}"""
        field("your should try")
        service.onText(" ")
        advance(400)
        assertEquals("you should try ", edit.text.toString())
        service.onKey(Bar.Key.DELETE, false)
        assertEquals("your should try ", edit.text.toString())
        service.onText(".")
        advance(150)
        assertEquals(listOf("your should try ."), requests.toList())
        assertEquals("your should try .", edit.text.toString())
    }

    @Test fun resumedTypingCancelsTheQuickPhrase() {
        phraseReply = """{"from":"your","to":"you"}"""
        phraseEntered = CountDownLatch(1); phraseRelease = CountDownLatch(1)
        field("your should try")
        service.onText(" ")
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400))
        assertTrue(phraseEntered!!.await(3, TimeUnit.SECONDS))
        service.onText("n")
        phraseRelease!!.countDown()
        settle()
        assertEquals("your should try n", edit.text.toString())
    }

    @Test fun waitsForTwoSecondsOfIdleAndResetsAfterEachKeystroke() {
        field("your should try i")
        service.onText("t")
        advance(1500); assertTrue(requests.isEmpty())
        service.onText(" ")
        advance(1999); assertTrue(requests.isEmpty())
        advance(1)
        assertEquals("you should try it ", edit.text.toString())
        assertEquals(listOf("your should try it"), requests.toList())
    }
    @Test fun aCompletedClauseStartsBeforeTheTwoSecondPause() {
        field("your should try")
        service.onText(",")
        advance(150)
        assertEquals("you should try,", edit.text.toString())
        assertEquals(listOf("your should try,"), requests.toList())
    }
    @Test fun aLineBreakAlsoCompletesTheTarget() {
        field("your should try", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE, EditorInfo.IME_ACTION_NONE)
        service.onKey(Bar.Key.ENTER, false)
        shadowOf(Looper.getMainLooper()).idle()
        val end = edit.length()
        service.onUpdateSelection(end - 1, end - 1, end, end, -1, -1)
        advance(150)
        assertEquals("you should try\n", edit.text.toString())
    }
    @Test fun aCompletedSentenceSurvivesTypingInTheNextSentenceAndUndoKeepsTheNewText() {
        entered = CountDownLatch(1); release = CountDownLatch(1)
        field("your should try."); check()
        assertTrue(entered!!.await(3, TimeUnit.SECONDS))
        service.onSpacePressed(); service.onText(" "); service.onSpaceReleased()
        service.onText("Next")
        assertEquals("your should try. Next", edit.text.toString(), "keys commit while the provider is blocked")
        release!!.countDown(); settle()
        assertEquals("you should try. Next", edit.text.toString())
        assertEquals(edit.length(), edit.selectionStart)
        service.onKey(Bar.Key.DELETE, false)
        assertEquals("your should try. Next", edit.text.toString())
        assertEquals(edit.length(), edit.selectionStart)
    }
    @Test fun resumedTypingCancelsAnUnfinishedTarget() {
        entered = CountDownLatch(1); release = CountDownLatch(1)
        field("your should try"); check(); assertTrue(entered!!.await(3, TimeUnit.SECONDS))
        service.onText(" again")
        release!!.countDown(); settle()
        assertEquals("your should try again", edit.text.toString())
    }
    @Test fun cleanupReadsAWholeLongSentenceWithoutGrowingThePerKeySnapshot() {
        val source = "your should try " + "this longer sentence with some context ".repeat(18)
        field(source)
        service.onText("."); advance(150)
        assertEquals(source.replace("your should", "you should") + ".", edit.text.toString())
        assertEquals(listOf(source + "."), requests.toList())
        service.onKey(Bar.Key.DELETE, false)
        assertEquals(source + ".", edit.text.toString())
    }
    @Test fun aPeriodInsideAContinuingWordDoesNotAllowAStaleCleanup() {
        entered = CountDownLatch(1); release = CountDownLatch(1)
        field("your should try."); check(); assertTrue(entered!!.await(3, TimeUnit.SECONDS))
        service.onText("com")
        release!!.countDown(); settle()
        assertEquals("your should try.com", edit.text.toString())
    }
    @Test fun anotherEditorNeverReceivesThePreviousResult() {
        entered = CountDownLatch(1); release = CountDownLatch(1)
        field("your should try."); check(); assertTrue(entered!!.await(3, TimeUnit.SECONDS))
        field("Other text")
        release!!.countDown(); settle()
        assertEquals("Other text", edit.text.toString())
    }
    @Test fun cursorMovementAndSelectionsCancelPendingCleanup() {
        entered = CountDownLatch(1); release = CountDownLatch(1)
        field("your should try."); check(); assertTrue(entered!!.await(3, TimeUnit.SECONDS))
        val end = edit.length(); edit.setSelection(0, 4)
        service.onUpdateSelection(end, end, 0, 4, -1, -1)
        release!!.countDown(); settle()
        assertEquals("your should try.", edit.text.toString()); assertEquals(0, edit.selectionStart)
    }
    @Test fun sourceEditedByTheAppCannotBeOverwritten() {
        entered = CountDownLatch(1); release = CountDownLatch(1)
        field("your should try."); check(); assertTrue(entered!!.await(3, TimeUnit.SECONDS))
        edit.setText("We should try."); edit.setSelection(edit.length())
        release!!.countDown(); settle()
        assertEquals("We should try.", edit.text.toString())
    }
    @Test fun multipleCompletedClausesAreCleanedOnceInOrder() {
        field("your should try. Worm until this is solved.")
        check(); settle(); advance(150)
        assertEquals("you should try. Work until this is solved.", edit.text.toString())
        assertEquals(listOf("your should try.", "Worm until this is solved."), requests.toList())
        assertEquals("you should try. ", contexts.last())
        advance(2500); assertEquals(2, requests.size)
    }
    @Test fun wholeSentenceCleanupCanRepairFormattingAndLongerChanges() {
        clean = { "What's your status?" }
        field("what  your status"); check(); settle()
        assertEquals("What's your status?", edit.text.toString())
        service.onKey(Bar.Key.DELETE, false)
        assertEquals("what  your status", edit.text.toString())
        check(); settle(); assertEquals("what  your status", edit.text.toString())
    }
    @Test fun highlightsSubmittedSentenceThenOnlyCorrectedWordsAndClears() {
        entered = CountDownLatch(1); release = CountDownLatch(1)
        field("Worm until this is solved"); check(); assertTrue(entered!!.await(3, TimeUnit.SECONDS))
        fun spans() = edit.text.getSpans(0, edit.length(), BackgroundColorSpan::class.java)
        assertTrue(spans().any { it.backgroundColor == TypingCheckHighlight.CHECKING })
        release!!.countDown(); settle()
        val corrected = spans().single { it.backgroundColor == TypingCheckHighlight.CORRECTED }
        assertEquals("Work", edit.text.substring(edit.text.getSpanStart(corrected), edit.text.getSpanEnd(corrected)))
        advance(850); assertTrue(spans().isEmpty())
    }
    @Test fun unchangedSentenceIsNotRepeatedAtEveryPause() {
        field("This is already correct"); check(); settle(); check(); settle()
        assertEquals(1, requests.size)
    }
    @Test fun failureCanRetryWithoutBlockingTyping() {
        completed = false
        field("your should try"); check(); settle()
        assertEquals("your should try", edit.text.toString())
        completed = true; advance(2000)
        assertEquals("you should try", edit.text.toString()); assertEquals(2, requests.size)
    }
    @Test fun sensitiveSearchAndPrivateFieldsNeverReachTheRemoteCleaner() {
        phraseReply = "keep"
        for ((type, options) in listOf(
            (InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD) to EditorInfo.IME_ACTION_DONE,
            (InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS) to EditorInfo.IME_ACTION_DONE,
            InputType.TYPE_CLASS_TEXT to EditorInfo.IME_ACTION_SEARCH,
            InputType.TYPE_CLASS_TEXT to (EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING))) {
            field("your should try", type, options); service.onText(" "); advance(400); check(); settle()
            assertEquals("your should try ", edit.text.toString())
        }
        assertTrue(requests.isEmpty()); assertTrue(phrases.isEmpty())
    }
    @Test fun unavailableOrAutocorrectOffMeansNoCleanup() {
        available = false; field("your should try"); check(); settle()
        available = true; Prefs.get(service).edit().putBoolean(Prefs.AUTOCORRECT, false).commit()
        shadowOf(Looper.getMainLooper()).idle(); check(); settle()
        assertTrue(requests.isEmpty())
    }
    @Test fun realWordsNeverBecomeGloballyLearnedSwaps() {
        clean = { if (it == "Can you okay the next song") "Can you play the next song" else it }
        field("Can you okay the next song"); check(); settle()
        assertEquals("Can you play the next song", edit.text.toString())
        val learned = R.getField<com.ryderdavid.voicebar.voice.LearnedFixes>(service, "learnedFixes")
        assertNull(learned.instead("okay"))
        field("Is it okay if I leave"); check(); settle()
        assertEquals("Is it okay if I leave", edit.text.toString())
        R.setField(service, "suggester", WordSuggester(listOf("okay", "play")))
        learned.accept(com.ryderdavid.voicebar.voice.LearnedFixes.Offer("okay", "play"))
        assertNull(R.callInstanceMethod<String?>(service, "learnedSpellingAlternative", R.ClassParameter.from(String::class.java, "okay")))
    }
}
