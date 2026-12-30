package com.ryderdavid.voicebar

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.PointF
import android.os.Binder
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputBinding
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.widget.EditText
import com.ryderdavid.voicebar.voice.WordLm
import com.ryderdavid.voicebar.voice.KeyGrid
import com.ryderdavid.voicebar.voice.TapEvidence
import com.ryderdavid.voicebar.voice.TapTrail
import com.ryderdavid.voicebar.voice.TapWindow
import com.ryderdavid.voicebar.voice.TypingDiagnostics
import com.ryderdavid.voicebar.voice.TypingSentenceModel
import com.ryderdavid.voicebar.voice.WordSuggester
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
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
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
        Prefs.get(service).edit().putBoolean(Prefs.AUTOCORRECT, true).putBoolean(Prefs.INSTANT_ONLY, false).putBoolean(Prefs.SWIPE_TYPING, false).putBoolean(Prefs.CLOUD_TYPING, false)
            .putString(Prefs.WORD_MODEL, Prefs.WORD_MODEL_FUTO).apply()
        ReflectionHelpers.setField(service, "bar", dock)
        ReflectionHelpers.setField(service, "keysOpen", true)
        work = ReflectionHelpers.getField(service, "swipeWork")
        shadowOf(Looper.getMainLooper()).idle() // the settings above reach the service, which queues a load of the real model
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
        // on the worker these belong to, so behind that load: finishing later, it would put its own model over this one
        work.submit {
            ReflectionHelpers.setField(service, "wordLm", model)
            ReflectionHelpers.setField(service, "wordLmKind", Prefs.WORD_MODEL_FUTO)
            ReflectionHelpers.setField(service, "wordLmReady", Prefs.WORD_MODEL_FUTO)
            ReflectionHelpers.setField(service, "cachedModelWanted", Prefs.WORD_MODEL_FUTO)
        }.get(10, TimeUnit.SECONDS)
        shadowOf(Looper.getMainLooper()).idle()
        field(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_DONE)
    }

    private fun field(type: Int, options: Int, initial: String = "", wrap: (InputConnection) -> InputConnection = { it }) {
        edit.inputType = type
        edit.imeOptions = options
        edit.setText(initial)
        edit.setSelection(edit.length())
        val info = EditorInfo().apply {
            inputType = type; imeOptions = options; packageName = "voicebar.search.test"; fieldId = 1
            initialSelStart = initial.length; initialSelEnd = initial.length
        }
        val ic = wrap(edit.onCreateInputConnection(info)!!)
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

    private data class ReplayWord(
        val literal: String,
        val candidates: List<String>,
        val strip: List<String>,
        val afterSpace: String,
    )

    /**
     * The words reported wrong on the Fold (2 Dec 2026), typed through the real keyboard with taps
     * off center as fast typing lands, and finished with Space. Names, places, months, languages
     * and abbreviations are words by use and get their capitals; slips are fixed, the long ones too.
     */
    /** PROBE (temporary): how contractions and names come out when typed plainly. */
    /** Apostrophes left out, names in lowercase, and the ordinary words that must stay as typed (center taps). */
    @Test fun apostrophesAndNamesComeOutRight() {
        val replay = TouchReplay()
        val lex = ReflectionHelpers.getField<ExecutorService>(service, "lexicalWork")
        val dict = com.ryderdavid.voicebar.voice.Dictionary.of(service)
        for (t in listOf("Allison", "Sara", "Kiren", "Shah")) dict.add(t)
        lex.submit { ReflectionHelpers.getField<WordSuggester>(service, "suggester").refreshPersonal() }.get(5, TimeUnit.SECONDS)
        fun run(prefix: String, typed: String): String {
            field(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_DONE, initial = prefix)
            update(); settle()
            for (ch in typed) {
                if (ch == ' ') { replay.type(" "); lex.submit {}.get(5, TimeUnit.SECONDS); settle(); lex.submit {}.get(5, TimeUnit.SECONDS); settle() }
                else if (ch.isLetter()) replay.tap(replay.point(ch))
                else service.onText(ch.toString())
                update(); settle()
            }
            replay.advance(1000); lex.submit {}.get(5, TimeUnit.SECONDS); settle()
            return edit.text.toString().removePrefix(prefix).trimEnd()
        }
        val words = linkedMapOf(
            "im" to "I'm", "ill" to "I'll", "wont" to "won't", "hed" to "he'd", "itd" to "it'd", "thatd" to "that'd",
            "whod" to "who'd", "wholl" to "who'll", "whatll" to "what'll", "wheres" to "where's", "hows" to "how's",
            "therell" to "there'll", "mightve" to "might've", "mustnt" to "mustn't", "neednt" to "needn't", "shant" to "shan't",
            "yall" to "y'all", "oclock" to "o'clock", "i'm" to "I'm", "i'll" to "I'll",
            // ordinary words in their own right stay
            "shed" to "shed", "wed" to "wed", "were" to "were", "well" to "well", "whys" to "whys",
            "allison" to "Allison", "sara" to "Sara", "kiren" to "Kiren", "shah" to "Shah", "john" to "John", "mike" to "Mike",
            "jake" to "Jake", "google" to "Google", "android" to "Android", "firefox" to "Firefox",
            "allisons" to "Allison's", "davids" to "David's", "todays" to "today's", "everyones" to "everyone's",
            // a word that's a word as typed keeps its s
            "johns" to "johns", "moms" to "moms",
            "dpnt" to "don't", "thsts" to "that's", "youte" to "you're", "didbt" to "didn't",
        )
        val got = linkedMapOf<String, String>()
        for (w in words.keys) got[w] = run("So ", "$w ")
        assertEquals(words, got)
        val sentences = linkedMapOf(
            "its a good day" to "it's a good day", "i think its fine" to "I think it's fine", "ill be there" to "I'll be there",
            "lets go now" to "let's go now", "it wont work" to "it won't work", "ask sarah and mike" to "ask Sarah and Mike",
            "i love the way its made" to "I love the way it's made", "its been a while" to "it's been a while",
            // the adjective and the possessive stay
            "she was ill" to "she was ill", "the dog wagged its tail" to "the dog wagged its tail", "he lets me" to "he lets me",
            "well be there soon" to "well be there soon",
        )
        val gotSentences = linkedMapOf<String, String>()
        for (s in sentences.keys) gotSentences[s] = run("", "$s ")
        assertEquals(sentences, gotSentences)
    }

    /** Splits that were put back with ⌫ in real use: no word salad from guessed spaces and two-letter scraps. */
    @Test fun runTogetherWordsSplitOnlyIntoRealPhrases() {
        val lex = ReflectionHelpers.getField<ExecutorService>(service, "lexicalWork")
        val s = ReflectionHelpers.getField<WordSuggester>(service, "suggester")
        val got = lex.submit<Map<String, String?>> {
            listOf("rathernthan", "untappable", "copium", "elisoxes", "composehermes", "programmatically", "mullvad", "slynumber",
                "glassdoor", "pollo", "inknownis", "wantnto", "thebtyped").associateWith { s.splitSlip(it) }
        }.get(5, TimeUnit.SECONDS)
        assertEquals("rather than", got["rathernthan"])
        assertEquals("want to", got["wantnto"])
        assertEquals("the typed", got["thebtyped"])
        for (w in listOf("untappable", "copium", "elisoxes", "composehermes", "programmatically", "mullvad", "slynumber", "pollo"))
            assertTrue(got[w] == null || got[w]!!.split(' ').size == 2 && got[w]!!.split(' ').none { it.length <= 2 }, "$w: ${got[w]}")
        assertTrue(got["glassdoor"] == null || got["glassdoor"] == "glass door", "glassdoor: ${got["glassdoor"]}")
    }

    @Test fun reportedWordsComeOutRight() {
        val replay = TouchReplay()
        val lex = ReflectionHelpers.getField<ExecutorService>(service, "lexicalWork")
        val nb = mapOf('q' to 'w','w' to 'e','e' to 'r','r' to 't','t' to 'y','y' to 'u','u' to 'i','i' to 'o','o' to 'i','p' to 'o',
            'a' to 's','s' to 'd','d' to 'f','f' to 'g','g' to 'h','h' to 'j','j' to 'k','k' to 'l','l' to 'k',
            'z' to 'x','x' to 'c','c' to 'v','v' to 'b','b' to 'n','n' to 'm','m' to 'n')
        val want = linkedMapOf(
            "english" to "English", "fyi" to "FYI", "june" to "June", "london" to "London", "iphone" to "iPhone",
            "pn" to "on", "autocorrext" to "autocorrect", "respceovely" to "respectively", "toucpijnt" to "touchpoint",
            "definately" to "definitely", "teh" to "the", "dont" to "don't", "may" to "may", "alot" to "a lot",
        )
        val got = linkedMapOf<String, String>()
        for (w in want.keys) {
            field(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_DONE, initial = "I said ")
            update(); settle()
            w.forEachIndexed { i, ch -> replay.tap(replay.point(ch, nb[ch], if (i % 2 == 0) .3f else .22f)) }
            update(); settle()
            replay.type(" ")
            lex.submit {}.get(5, TimeUnit.SECONDS); settle(); lex.submit {}.get(5, TimeUnit.SECONDS); settle()
            got[w] = edit.text.toString().removePrefix("I said ").trimEnd()
        }
        assertEquals(want, got)
    }

    /**
     * Two slips in one word ("kigratr" for "migrate", reported on the Fold 8, 7 Dec 2026), typed
     * through the real keyboard: fixed before Space, whether the slipped taps leaned toward the
     * keys meant or sat in the middle of the keys hit. The fix waits for the search, never Space.
     */
    @Test fun aWordWithTwoSlipsIsFixedBySpace() {
        val replay = TouchReplay()
        val lex = ReflectionHelpers.getField<ExecutorService>(service, "lexicalWork")
        for (lean in listOf(true, false)) {
            field(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_DONE, initial = "You may need to ")
            update(); settle()
            "kigratr".forEachIndexed { i, ch ->
                replay.tap(when {
                    lean && i == 0 -> replay.point(ch, 'm', .45f)
                    lean && i == 6 -> replay.point(ch, 'e', .45f)
                    else -> replay.point(ch)
                })
            }
            replay.advance(100); settle(); update(); settle()
            assertEquals("migrate", dock.keySuggestions.firstOrNull(), "lean=$lean: ${dock.keySuggestions}")
            replay.type(" ")
            lex.submit {}.get(5, TimeUnit.SECONDS); settle()
            assertEquals("You may need to migrate ", edit.text.toString(), "lean=$lean: ${replay.emissions}")
        }
    }

    /**
     * Space before the fix was showing (voicebar-c3y): where misspellings are underlined ("Correct
     * only as you type"), the word stays as typed and gets the underline, never a change behind
     * you; with later cleanup on, the finished-word check still puts it right.
     */
    @Test fun aFixNotShowingBySpaceIsUnderlinedNotChangedBehindYou() {
        val replay = TouchReplay()
        val lex = ReflectionHelpers.getField<ExecutorService>(service, "lexicalWork")
        for (instant in listOf(true, false)) {
            Prefs.get(service).edit().putBoolean(Prefs.INSTANT_ONLY, instant).apply()
            field(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_DONE, initial = "You may need to ")
            update(); settle()
            replay.type("kigratr ")
            lex.submit {}.get(5, TimeUnit.SECONDS); settle()
            replay.advance(1500); lex.submit {}.get(5, TimeUnit.SECONDS); settle()
            val marks = ReflectionHelpers.getField<Map<Int, String>>(service, "misspellMarks")
            if (instant) {
                assertEquals("You may need to kigratr ", edit.text.toString())
                assertTrue("kigratr" in marks.values, "underlined: $marks")
            } else {
                assertEquals("You may need to migrate ", edit.text.toString())
            }
        }
    }

    /** A word broken by a stray space with a slip on top ("ai h" for "with") is put back together. */
    @Test fun aBrokenWordWithASlipIsJoined() {
        val replay = TouchReplay()
        val lex = ReflectionHelpers.getField<ExecutorService>(service, "lexicalWork")
        val got = linkedMapOf<String, String>()
        for ((typed, want) in listOf("ai h" to "with", "ig noring" to "ignoring", "a part" to "a part", "is a" to "is a")) {
            field(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_DONE, initial = "I said ")
            update(); settle()
            replay.type(typed)
            update(); settle()
            replay.type(" ")
            lex.submit {}.get(5, TimeUnit.SECONDS); settle(); lex.submit {}.get(5, TimeUnit.SECONDS); settle()
            got[typed] = edit.text.toString().removePrefix("I said ").trimEnd()
            assertEquals(want, got[typed], "$typed: ${replay.emissions}")
        }
    }

    /**
     * voicebar-vnp1: an empty field's strip shows the voice bar's shortcut keys, as chosen in settings
     * and in the bar's order; a tap does what the bar's key does. Space never takes one, and they go
     * once there's text, and never show in a password field.
     */
    @Test fun anEmptyFieldShowsTheShortcutRowKeys() {
        val replay = TouchReplay()
        field(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_DONE)
        service.getSystemService(ClipboardManager::class.java)!!.setPrimaryClip(ClipData.newPlainText("fixture", "meet at 5pm"))
        ReflectionHelpers.callInstanceMethod<Unit>(service, "refreshCanPaste",
            ReflectionHelpers.ClassParameter.from(Boolean::class.javaPrimitiveType!!, true))
        update(); settle()
        assertEquals(QuickKey.DEFAULT.map { StripChoice.Role.QUICK to it.pref }, dock.keyStripChoices.map { it.role to it.text })
        // a flick right on space puts in a word, never a shortcut
        val space = replay.point(' ')
        replay.event(MotionEvent.ACTION_DOWN, 7 to space)
        replay.event(MotionEvent.ACTION_UP, 7 to PointF(space.x + 120f, space.y))
        settle()
        assertTrue(edit.text.isBlank(), "flick: '${edit.text}'")
        // Paste pastes
        fun cell(key: QuickKey): PointF {
            val i = dock.keyStripChoices.indexOfFirst { it.quickKey == key }
            assertTrue(i >= 0, "$key in ${dock.keyStripChoices}")
            val r = dock.testKeys.testQuickCell(i)
            return PointF(r.centerX(), r.centerY() + dock.testBarTop)
        }
        replay.tap(cell(QuickKey.PASTE))
        settle()
        assertEquals("meet at 5pm", edit.text.toString())
        update(); settle()
        assertTrue(dock.keyStripChoices.none { it.quickKey != null }, "no shortcut keys once the field has text")

        // the keys and order chosen in settings, the filter last as on the bar; shown even with the bar's row hidden
        Prefs.get(service).edit().putString(Prefs.QUICK_KEYS, "filter,last_dictation,undo").putBoolean(Prefs.QUICK_ROW, false).apply()
        DictationHistory.of(service).add("see you there", "See you there.")
        field(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_DONE)
        update(); settle()
        assertEquals(listOf(QuickKey.LAST_DICTATION, QuickKey.UNDO, QuickKey.FILTER), dock.keyStripChoices.map { it.quickKey })
        replay.tap(cell(QuickKey.LAST_DICTATION))
        settle()
        assertEquals("See you there.", edit.text.toString(), "the last dictation key types it again")

        field(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD, EditorInfo.IME_ACTION_DONE)
        update(); settle()
        assertTrue(dock.keyStripChoices.none { it.shortcut }, "never in a password field")
    }

    @Test fun tapAccuracyDecoderShipsEnabled() {
        assertTrue(ReflectionHelpers.getField(service, "tapDecodingEnabled"))
    }

    /** Test-only detail for public fixtures. The live diagnostics never receive these values. */
    private inner class TouchReplay(disableWordModel: Boolean = true, widthDp: Int = 440) {
        val geometry = mutableListOf<String>()
        val emissions = mutableListOf<String>()
        private val looper = shadowOf(Looper.getMainLooper())
        private var downAt = 0L

        init {
            if (disableWordModel) {
                Prefs.get(service).edit().putString(Prefs.WORD_MODEL, Prefs.WORD_MODEL_OFF).apply()
                ReflectionHelpers.setField(service, "cachedModelWanted", Prefs.WORD_MODEL_OFF)
            }
            dock.listener = object : Bar.Listener by service {
                override fun onText(text: String) {
                    emissions += text
                    service.onText(text)
                }
                override fun onTapText(text: String, evidence: TapEvidence) {
                    emissions += text
                    service.onTapText(text, evidence)
                }
            }
            dock.testSetBottomInset(0)
            dock.reloadSettings()
            dock.openKeys(remember = false)
            dock.settle()
            val width = (widthDp * dock.resources.displayMetrics.density).toInt()
            dock.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), 0)
            dock.layout(0, 0, width, dock.measuredHeight)
            dock.settle()
            update()
            settle()
        }

        fun point(ch: Char, toward: Char? = null, fraction: Float = .46f): PointF {
            val r = assertNotNull(dock.testKeys.testKey(ch.lowercaseChar().toString()), ch.toString())
            val x = if (toward == null) r.centerX() else {
                val n = assertNotNull(dock.testKeys.testKey(toward.toString()))
                r.centerX() + (n.centerX() - r.centerX()) * fraction
            }
            return PointF(x, r.centerY() + dock.testBarTop)
        }

        fun advance(ms: Long) = looper.idleFor(Duration.ofMillis(ms))

        fun type(text: String) { text.forEach { tap(point(it)) } }

        fun edge(ch: Char, toward: Char, fraction: Float) {
            dock.testKeys.letterOdds = FloatArray(26) { if (it == ch - 'a') 1f else 0f }
            tap(point(ch, toward, fraction))
        }

        fun stripPoint(text: String): PointF {
            val index = dock.keyStripChoices.indexOfFirst { it.text == text }
            assertTrue(index >= 0, "$text is selectable in ${dock.keyStripChoices}")
            val slot = dock.testKeys.testSlot(if (index < 2) 1 - index else index)
            return PointF(slot.centerX(), slot.centerY() + dock.testBarTop)
        }

        fun edgeSpace() {
            val key = assertNotNull(dock.testKeys.testKey(" "))
            dock.testKeys.spaceOdds = .99f
            tap(PointF(key.centerX(), key.top + 1f + dock.testBarTop))
        }

        fun madeSlip(first: String = "ma", uncertainSpace: Boolean = false) {
            type(first)
            if (uncertainSpace) edgeSpace() else type(" ")
            tap(point('k', 'j'))
            type("de")
        }

        fun activeEvidence(): TapWindow.Active? = ReflectionHelpers.getField<TapWindow>(service, "tapWindow")
            .active(edit.text.toString(), ReflectionHelpers.getField<Long>(service, "editorRevision"))

        fun event(action: Int, vararg points: Pair<Int, PointF>) {
            looper.idleFor(Duration.ofMillis(8))
            val now = SystemClock.uptimeMillis()
            val masked = action and MotionEvent.ACTION_MASK
            if (masked == MotionEvent.ACTION_DOWN) downAt = now
            val e = MotionEvent.obtain(downAt, now, action, points.size,
                points.map { (id, _) -> MotionEvent.PointerProperties().apply { this.id = id; toolType = MotionEvent.TOOL_TYPE_FINGER } }.toTypedArray(),
                points.map { (_, point) -> MotionEvent.PointerCoords().apply { x = point.x; y = point.y; pressure = 1f; size = 1f } }.toTypedArray(),
                0, 0, 1f, 1f, 0, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, 0)
            if (masked == MotionEvent.ACTION_DOWN || masked == MotionEvent.ACTION_POINTER_DOWN) {
                val p = points[e.actionIndex].second
                val key = ReflectionHelpers.callInstanceMethod<PopKeys.Key?>(dock.testKeys, "keyAt",
                    ReflectionHelpers.ClassParameter.from(Float::class.javaPrimitiveType!!, p.x),
                    ReflectionHelpers.ClassParameter.from(Float::class.javaPrimitiveType!!, p.y - dock.testBarTop))
                if (key != null) geometry += key.label
            }
            try { assertTrue(dock.dispatchTouchEvent(e), "action $action for ${points.toList()}") } finally { e.recycle() }
        }

        fun tap(point: PointF) {
            event(MotionEvent.ACTION_DOWN, 7 to point)
            event(MotionEvent.ACTION_UP, 7 to point)
        }

        fun pair(first: PointF, second: PointF, liftFirst: Boolean) {
            event(MotionEvent.ACTION_DOWN, 7 to first)
            event(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 7 to first, 12 to second)
            val index = if (liftFirst) 0 else 1
            event(MotionEvent.ACTION_POINTER_UP or (index shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 7 to first, 12 to second)
            if (liftFirst) event(MotionEvent.ACTION_UP, 12 to second) else event(MotionEvent.ACTION_UP, 7 to first)
        }

        fun finishWord(): ReplayWord {
            val literal = WordSuggester.currentWord(edit.text.toString())
            val strip = dock.keySuggestions.toList()
            val taps = ReflectionHelpers.getField<TapTrail>(service, "tapTrail").forWord(literal)
            val grid = ReflectionHelpers.getField<KeyGrid?>(service, "keyGrid")
            var candidates = emptyList<String>()
            if (taps != null && grid != null) ReflectionHelpers.getField<WordSuggester>(service, "suggester")
                .correct(literal, taps, grid, lm = { candidates = it; null })
            tap(point(' '))
            return ReplayWord(literal, candidates, strip, edit.text.toString())
        }

        fun afterDelay(): String {
            looper.idleFor(Duration.ofMillis(650))
            ReflectionHelpers.getField<ExecutorService>(service, "lexicalWork").submit {}.get(3, TimeUnit.SECONDS)
            settle()
            return edit.text.toString()
        }
    }

    @Test fun publicSentenceReplaysFromMotionEventsThroughTheStripAndEditor() {
        ReflectionHelpers.setField(service, "tapDecodingEnabled", false)
        val replay = TouchReplay()
        data class Fixture(
            val input: String,
            val edges: Map<Int, Char> = emptyMap(),
            val overlap: Boolean? = null,
            val emitted: String = input,
        )
        val fixtures = listOf(
            Fixture("The one you made was too tight"),
            Fixture("The ine you made was too tight", mapOf(4 to 'o')),
            Fixture("The one you made was too roght", mapOf(26 to 'i')),
            Fixture("The one you made was too roght", mapOf(25 to 't', 26 to 'i'), emitted = "The one you made was too toght"),
            Fixture("The one you ma de was too tight"),
            Fixture("The one you makde was too tight"),
            Fixture("The one you made was too tight", overlap = true),
            Fixture("The one you made was too tight", overlap = false),
        )
        for (fixture in fixtures) {
            field(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, EditorInfo.IME_ACTION_DONE)
            update()
            replay.geometry.clear(); replay.emissions.clear()
            val words = mutableListOf<ReplayWord>()
            val start = if (fixture.overlap == null) 0 else {
                replay.pair(replay.point('t'), replay.point('h'), fixture.overlap)
                2
            }
            for (i in start until fixture.input.length) {
                val ch = fixture.input[i]
                if (ch == ' ') words += replay.finishWord() else replay.tap(replay.point(ch, fixture.edges[i]))
            }
            words += replay.finishWord()
            val delayed = replay.afterDelay()
            assertEquals(fixture.input.lowercase() + " ", replay.geometry.joinToString(""), "geometric keys for $fixture")
            assertEquals(fixture.emitted + " ", replay.emissions.joinToString(""), "emitted characters for $fixture")
            assertEquals(fixture.input.count { it == ' ' } + 1, words.size)
            assertTrue(words.all { it.afterSpace.endsWith(' ') })
            assertTrue(delayed.endsWith(' '))
            if (fixture.input.contains(" ine ")) {
                val ine = words[1]
                assertEquals("ine", ine.literal)
                assertTrue("one" in ine.candidates)
                assertEquals(listOf("inevitable", "inequality", "inevitably"), ine.strip)
                assertEquals("The ine ", ine.afterSpace)
            }
            if (fixture.emitted.endsWith("roght")) {
                assertEquals("right", words.last().candidates.first())
                assertEquals("right", words.last().strip.first())
                assertTrue(words.last().afterSpace.endsWith("right "))
                assertTrue(delayed.endsWith("right "))
            }
        }
    }

    @Test fun theEvidenceWindowTracksOnlySuccessfulTapsAndOneKeyboardBoundary() {
        val replay = TouchReplay()
        ReflectionHelpers.setField(service, "tapDecodingEnabled", true)
        for (firstLiftsFirst in listOf(true, false)) {
            field(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_DONE)
            replay.emissions.clear()
            replay.pair(replay.point('m'), replay.point('a'), firstLiftsFirst)
            assertEquals(listOf("m", "a"), replay.emissions)
            assertEquals("ma", edit.text.toString())
            assertEquals(listOf('m', 'a'), assertNotNull(replay.activeEvidence()).letters.map { it.emitted })
            assertTrue(assertNotNull(replay.activeEvidence()).letters.all { it.kind == TapEvidence.Kind.OVERLAP })
        }
        replay.type(" kde")
        assertEquals("ma kde", edit.text.toString())
        val active = assertNotNull(replay.activeEvidence())
        assertEquals("kde", active.word)
        assertEquals(listOf('k', 'd', 'e'), active.letters.map { it.emitted })
        val joined = assertNotNull(active.boundary)
        assertEquals("ma", joined.word)
        assertEquals(listOf('m', 'a'), joined.letters.map { it.emitted })
        assertEquals(' ', joined.space.emitted)
        assertTrue(joined.space.center)

        val canceled = replay.point('o')
        replay.event(MotionEvent.ACTION_DOWN, 7 to canceled)
        replay.event(MotionEvent.ACTION_CANCEL, 7 to canceled)
        assertEquals("ma kde", edit.text.toString())
        assertEquals(3, assertNotNull(replay.activeEvidence()).letters.size)

        field(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_DONE)
        val a = replay.point('a')
        val s = replay.point('s').apply { offset(-3f, 1f) }
        replay.event(MotionEvent.ACTION_DOWN, 7 to a)
        replay.event(MotionEvent.ACTION_MOVE, 7 to s)
        replay.event(MotionEvent.ACTION_UP, 7 to s)
        assertEquals("s", edit.text.toString())
        val rolled = assertNotNull(replay.activeEvidence()).letters.single()
        assertEquals(TapEvidence.Kind.ROLL, rolled.kind)
        assertEquals(s.x, rolled.measured.x, .001f)

        val alternate = replay.point('e')
        replay.event(MotionEvent.ACTION_DOWN, 7 to alternate)
        replay.advance(PopKeys.HOLD_MS + 10)
        replay.event(MotionEvent.ACTION_UP, 7 to alternate)
        assertEquals("s3", edit.text.toString())
        assertNull(replay.activeEvidence())

        field(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_DONE, "ma ")
        replay.type("kde")
        assertNull(assertNotNull(replay.activeEvidence()).boundary, "a new field with pre-existing text has no tapped boundary")
        edit.setSelection(1, 2)
        service.onUpdateSelection(6, 6, 1, 2, -1, -1)
        assertNull(replay.activeEvidence())

        field(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_DONE)
        replay.type("ma")
        service.getSystemService(ClipboardManager::class.java)!!.setPrimaryClip(ClipData.newPlainText("fixture", " kde"))
        service.onEdit(Bar.EditAction.PASTE)
        assertEquals("ma kde", edit.text.toString())
        assertNull(replay.activeEvidence())
    }

    @Test fun movementAndLayoutChangesNeverSupplyOrdinaryTapEvidence() {
        val replay = TouchReplay()
        ReflectionHelpers.setField(service, "tapDecodingEnabled", true)
        replay.type("ma")
        val space = replay.point(' ')
        val drag = PointF(space.x - 60f, space.y)
        replay.event(MotionEvent.ACTION_DOWN, 7 to space)
        replay.advance(PopKeys.FLICK_MS + 10)
        replay.event(MotionEvent.ACTION_MOVE, 7 to drag)
        replay.event(MotionEvent.ACTION_UP, 7 to drag)
        assertEquals("ma", edit.text.toString())
        assertNull(replay.activeEvidence())

        field(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_DONE)
        replay.type("ma")
        dock.keySuggestions = listOf("world")
        val flick = PointF(space.x + 75f, space.y)
        replay.event(MotionEvent.ACTION_DOWN, 7 to space)
        replay.event(MotionEvent.ACTION_MOVE, 7 to flick)
        replay.event(MotionEvent.ACTION_UP, 7 to flick)
        assertEquals("world ", edit.text.toString())
        assertNull(replay.activeEvidence())

        field(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_DONE)
        replay.type("ma")
        // The production resize grip changes the keyboard's measured layout.
        val handle = dock.testKeys.testHandle
        val start = PointF(handle.centerX(), handle.centerY() + dock.testBarTop)
        val end = PointF(start.x, start.y - 42f)
        replay.event(MotionEvent.ACTION_DOWN, 7 to start)
        replay.advance(PopKeys.HANDLE_HOLD_MS + 10)
        assertTrue(dock.testKeys.resizing)
        replay.event(MotionEvent.ACTION_MOVE, 7 to end)
        replay.event(MotionEvent.ACTION_UP, 7 to end)
        dock.measure(View.MeasureSpec.makeMeasureSpec(dock.width, View.MeasureSpec.EXACTLY), 0)
        dock.layout(0, 0, dock.width, dock.measuredHeight)
        dock.settle()
        assertEquals("ma", edit.text.toString())
        assertNull(replay.activeEvidence())

        field(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_DONE)
        replay.type("ma")
        Prefs.get(service).edit().putBoolean(Prefs.SWIPE_LOADING, true).commit()
        dock.testKeys.swipeEnabled = true
        replay.event(MotionEvent.ACTION_DOWN, 7 to replay.point('q'))
        replay.event(MotionEvent.ACTION_MOVE, 7 to replay.point('w'))
        replay.event(MotionEvent.ACTION_MOVE, 7 to replay.point('e'))
        replay.event(MotionEvent.ACTION_UP, 7 to replay.point('r'))
        assertNull(replay.activeEvidence(), "starting a swipe drops the ordinary-letter evidence even if the swipe model cannot load")
        settle()
        assertEquals("ma", edit.text.toString())
    }

    @Test fun spaceUsesTheVisibleAutomaticRoleAndLeavesManualRepairsForExplicitChoice() {
        val replay = TouchReplay()
        ReflectionHelpers.setField(service, "tapDecodingEnabled", true)
        replay.tap(replay.point('i', 'o'))
        replay.type("ne")
        val one = dock.keyStripChoices.first { it.text == "one" }
        assertEquals(StripChoice.Role.MANUAL, one.role)
        assertEquals("ine", one.source)
        assertEquals(0, one.start)
        assertEquals(3, one.end)
        assertFalse(dock.keyCorrectionPending)
        replay.type(" ")
        assertEquals("ine ", edit.text.toString())

        field(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_DONE)
        replay.type("teh")
        val the = dock.keyStripChoices.first()
        assertEquals("the", the.text)
        assertEquals(StripChoice.Role.AUTOMATIC, the.role)
        assertEquals(StripChoice.Role.LITERAL, dock.keyStripChoices[1].role)
        replay.type(" ")
        assertEquals("the ", edit.text.toString())
    }

    @Test fun aFullSpanChoiceReplacesOnceAndImmediateBackspaceRestoresTheExactTypedSpan() {
        val replay = TouchReplay()
        ReflectionHelpers.setField(service, "tapDecodingEnabled", true)
        field(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_DONE, "You ")
        replay.madeSlip()
        assertEquals("You ma kde", edit.text.toString())
        val choice = dock.keyStripChoices.first { it.text == "made" }
        assertEquals(StripChoice.Role.MANUAL, choice.role)
        assertEquals("ma kde", choice.source)
        assertEquals(4, choice.start)
        assertEquals(10, choice.end)
        replay.tap(replay.stripPoint("made"))
        assertEquals("You made ", edit.text.toString())
        service.onKey(Bar.Key.DELETE, false)
        assertEquals("You ma kde", edit.text.toString())
        update()
        assertFalse(dock.keyStripChoices.any { it.text == "made" && it.role == StripChoice.Role.AUTOMATIC })

        field(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_DONE, "You ")
        replay.madeSlip(uncertainSpace = true)
        assertTrue(dock.keyStripChoices.none { it.role == StripChoice.Role.AUTOMATIC })
    }

    @Test fun spaceAcceptsTheCapitalizedFullSpanAndUndoRestoresItsCase() {
        val replay = TouchReplay()
        ReflectionHelpers.setField(service, "tapDecodingEnabled", true)
        field(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, EditorInfo.IME_ACTION_DONE)
        update()
        replay.madeSlip(uncertainSpace = true)
        assertEquals("Ma kde", edit.text.toString())
        assertEquals("Made", dock.keyStripChoices.first().text)
        assertEquals(StripChoice.Role.AUTOMATIC, dock.keyStripChoices.first().role)
        replay.type(" ")
        assertEquals("Made ", edit.text.toString())
        service.onKey(Bar.Key.DELETE, false)
        assertEquals("Ma kde", edit.text.toString())
    }

    @Test fun aCapturedRepairRejectsStaleSelectionFieldAndEditorFailure() {
        val replay = TouchReplay()
        ReflectionHelpers.setField(service, "tapDecodingEnabled", true)
        field(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_DONE, "You ")
        replay.madeSlip()
        var slot = replay.stripPoint("made")
        replay.event(MotionEvent.ACTION_DOWN, 7 to slot)
        edit.setSelection(4, 6)
        service.onUpdateSelection(10, 10, 4, 6, -1, -1)
        replay.event(MotionEvent.ACTION_UP, 7 to slot)
        assertEquals("You ma kde", edit.text.toString())

        field(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_DONE, "You ")
        replay.madeSlip()
        slot = replay.stripPoint("made")
        replay.event(MotionEvent.ACTION_DOWN, 7 to slot)
        field(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_DONE, "Other field")
        replay.event(MotionEvent.ACTION_UP, 7 to slot)
        assertEquals("Other field", edit.text.toString())

        var rejected = 0
        field(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_DONE, "You ") { ic ->
            object : InputConnectionWrapper(ic, false) {
                override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
                    if (text?.toString() == "made ") { rejected++; return false }
                    return super.commitText(text, newCursorPosition)
                }
            }
        }
        replay.madeSlip()
        replay.tap(replay.stripPoint("made"))
        assertEquals(1, rejected)
        assertEquals("You ma kde", edit.text.toString())
        assertNull(ReflectionHelpers.getField<Pair<String, String>?>(service, "lastFix"))

        field(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_DONE)
        replay.type("inev")
        assertEquals(StripChoice.Role.COMPLETION, dock.keyStripChoices.first { it.text == "inevitable" }.role)
        replay.tap(replay.stripPoint("inevitable"))
        assertEquals("inevitable ", edit.text.toString())
    }

    @Test fun aLateContextResultCannotChangeTheChoiceUnderAFingerOrAfterTheNextLetter() {
        val replay = TouchReplay()
        ReflectionHelpers.setField(service, "tapDecodingEnabled", true)
        val fake = object : WordLm {
            override val name = "fixed tap scores"
            override fun score(before: String, candidates: List<String>): FloatArray? {
                if (before != "The " || "ine" !in candidates || "one" !in candidates) return null
                previewEntered?.countDown()
                previewRelease?.await(3, TimeUnit.SECONDS)
                return FloatArray(candidates.size) { if (candidates[it] == "one") -.5f else -8f }
            }
            override fun close() {}
        }
        ReflectionHelpers.setField(service, "cachedModelWanted", Prefs.WORD_MODEL_FUTO)
        ReflectionHelpers.setField(service, "wordLmKind", Prefs.WORD_MODEL_FUTO)
        ReflectionHelpers.setField(service, "wordLm", fake)
        for (cadence in listOf(35L, 50L, 80L, 120L)) {
            field(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_DONE, "The ")
            previewEntered = CountDownLatch(1)
            previewRelease = CountDownLatch(1)
            // Fix the hit-test prior so this clock fixture isolates downstream races.
            dock.testKeys.letterOdds = FloatArray(26) { 1f / 26f }
            replay.tap(replay.point('i', 'o', .49f))
            replay.advance(cadence - 16)
            replay.type("n")
            replay.advance(cadence - 16)
            replay.type("e")
            assertEquals("The ine", edit.text.toString())
            val held = dock.keyStripChoices
            val manual = held.first { it.text == "one" }
            assertEquals(StripChoice.Role.MANUAL, manual.role)
            replay.advance(70)
            assertTrue(previewEntered!!.await(2, TimeUnit.SECONDS), "$cadence ms reaches the contextual worker")
            val press = when (cadence) {
                35L -> replay.point(' ')
                50L -> replay.stripPoint("one")
                else -> null
            }
            if (press != null) replay.event(MotionEvent.ACTION_DOWN, 7 to press)
            if (cadence == 80L) replay.type("x")
            previewRelease!!.countDown()
            settle()
            if (press != null) {
                assertEquals(held, dock.keyStripChoices)
                replay.event(MotionEvent.ACTION_UP, 7 to press)
            }
            when (cadence) {
                35L -> assertEquals("The ine ", replay.afterDelay(), "a manual-only choice never becomes a finished-word edit")
                50L -> assertEquals("The one ", edit.text.toString())
                80L -> {
                    assertEquals("The inex", edit.text.toString())
                    assertTrue(dock.keyStripChoices.none { it.source == "ine" })
                }
                120L -> {
                    assertEquals("The ine", edit.text.toString(), "a context result only prepares the final word's strip")
                    assertEquals("one", dock.keyStripChoices.first().text)
                    assertEquals(StripChoice.Role.AUTOMATIC, dock.keyStripChoices.first().role)
                }
            }
        }
        field(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_DONE, "The ")
        previewEntered = CountDownLatch(1)
        previewRelease = CountDownLatch(1)
        dock.testKeys.letterOdds = FloatArray(26) { 1f / 26f }
        replay.tap(replay.point('i', 'o', .49f))
        replay.type("ne")
        replay.advance(70)
        assertTrue(previewEntered!!.await(2, TimeUnit.SECONDS))
        Prefs.get(service).edit().putBoolean(Prefs.AUTOCORRECT, false).commit()
        replay.advance(0)
        previewRelease!!.countDown()
        settle()
        assertTrue(dock.keyStripChoices.none { it.role == StripChoice.Role.AUTOMATIC || it.role == StripChoice.Role.MANUAL })
        replay.type(" ")
        assertEquals("The ine ", edit.text.toString())
    }

    @Test fun theStagedDecoderRespectsFieldAndLiteralSpanPolicies() {
        val replay = TouchReplay()
        ReflectionHelpers.setField(service, "tapDecodingEnabled", true)
        val plain = InputType.TYPE_CLASS_TEXT
        val done = EditorInfo.IME_ACTION_DONE
        val search = EditorInfo.IME_ACTION_SEARCH
        data class Field(val type: Int, val options: Int = done, val prefix: String = "", val hidden: Boolean = false)
        val contexts = listOf(
            Field(plain or InputType.TYPE_TEXT_VARIATION_PASSWORD, hidden = true),
            Field(plain or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, hidden = true),
            Field(plain or InputType.TYPE_TEXT_VARIATION_URI, hidden = true),
            // voicebar-u77: the strip shows completions here, but no repair (automatic or manual) and no replacement
            Field(plain or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS),
            Field(plain, prefix = "acct_"),
            Field(plain, prefix = "https://example.com/"),
            Field(plain, search, "\"find "),
            Field(plain, search, "tag:"),
            Field(plain, search, "can you "),
        )
        val diagnostics = ReflectionHelpers.getField<TypingDiagnostics>(service, "typingDiagnostics").apply { enabled = true }
        for ((type, options, prefix, hidden) in contexts) {
            field(type, options, prefix)
            replay.type("teh")
            assertNull(replay.activeEvidence())
            assertTrue(dock.keyStripChoices.none { it.role == StripChoice.Role.AUTOMATIC || it.role == StripChoice.Role.MANUAL })
            if (hidden) assertTrue(dock.keySuggestions.isEmpty())
            replay.type(" ")
            assertEquals(prefix + "teh ", edit.text.toString())
        }
        val lexicon = ReflectionHelpers.getField<WordSuggester>(service, "suggester")
        val saved = lexicon.save()
        field(plain, done or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING)
        replay.madeSlip()
        assertNull(replay.activeEvidence())
        assertTrue(dock.keyStripChoices.none { ' ' in it.source })
        replay.type(" ")
        assertEquals(saved, lexicon.save())
        assertTrue(diagnostics.totals().events.isEmpty())
    }

    @Test fun theStagedStripPreservesDoubleSpaceAndPredictionFlick() {
        val replay = TouchReplay(disableWordModel = false)
        ReflectionHelpers.setField(service, "tapDecodingEnabled", true)
        replay.type("hello  ")
        assertEquals("hello. ", edit.text.toString())
        field(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_DONE)
        replay.type("hello ")
        settle()
        assertEquals(StripChoice.Role.PREDICTION, dock.keyStripChoices.first { it.text == "world" }.role)
        val space = replay.point(' ')
        val flick = PointF(space.x + 75f, space.y)
        replay.event(MotionEvent.ACTION_DOWN, 7 to space)
        replay.event(MotionEvent.ACTION_MOVE, 7 to flick)
        replay.event(MotionEvent.ACTION_UP, 7 to flick)
        assertEquals("hello world ", edit.text.toString())
    }

    private fun replayPublicCandidateSentence(replay: TouchReplay) {
        field(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, EditorInfo.IME_ACTION_DONE)
        update()
        replay.type("the ")
        replay.edge('i', 'o', .46f)
        replay.type("ne")
        assertEquals(StripChoice.Role.MANUAL, dock.keyStripChoices.first { it.text == "one" }.role)
        replay.type(" ")
        assertEquals("The ine ", edit.text.toString())
        replay.type("you ")
        replay.madeSlip(uncertainSpace = true)
        assertEquals("The ine you ma kde", edit.text.toString())
        assertEquals("made", dock.keyStripChoices.first().text)
        replay.type(" ")
        assertEquals("The ine you made ", edit.text.toString())
        replay.type("was too ")
        replay.edge('r', 't', .60f)
        replay.edge('o', 'i', .60f)
        replay.type("ght")
        assertEquals("The ine you made was too roght", edit.text.toString())
        assertEquals(StripChoice.Role.MANUAL, dock.keyStripChoices.first { it.text == "tight" }.role)
        replay.tap(replay.stripPoint("tight"))
        assertEquals("The ine you made was too tight ", edit.text.toString())
        service.onKey(Bar.Key.DELETE, false)
        assertEquals("The ine you made was too roght", edit.text.toString())
    }

    @Test fun theCandidatePipelineIsObservableBeforeAnyLaterCleanup() {
        val replay = TouchReplay()
        ReflectionHelpers.setField(service, "tapDecodingEnabled", true)
        replayPublicCandidateSentence(replay)
        assertEquals("The ine you made was too roght", replay.afterDelay())

        field(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_DONE, "We ")
        replay.type("mar")
        replay.edgeSpace()
        replay.edge('h', 'g', .46f)
        replay.type("ket")
        assertEquals("We mar hket", edit.text.toString())
        val heldOut = assertNotNull(dock.keyStripChoices.firstOrNull { it.text == "market" }, dock.keySuggestions.toString())
        assertEquals("mar hket", heldOut.source)
        replay.tap(replay.stripPoint("market"))
        assertEquals("We market ", edit.text.toString())
        service.onKey(Bar.Key.DELETE, false)
        assertEquals("We mar hket", edit.text.toString())

        field(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_DONE, "I said ")
        replay.type("h")
        replay.edge('r', 'e', .46f)
        replay.type("llo ")
        assertEquals("I said hello ", edit.text.toString())
    }

    @Test fun delayedFakeCleanupOnlyChangesItsSeparateStillCurrentTarget() {
        val replay = TouchReplay()
        ReflectionHelpers.setField(service, "tapDecodingEnabled", true)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        ReflectionHelpers.setField(service, "sentenceModel", object : TypingSentenceModel {
            override fun available(context: android.content.Context) = true
            override fun remote(context: android.content.Context) = false
            override fun check(context: android.content.Context, text: String, preserved: Collection<String>, before: String,
                active: () -> Boolean): TypingSentenceModel.Reply {
                entered.countDown()
                release.await(3, TimeUnit.SECONDS)
                return TypingSentenceModel.Reply("<text>${text.replace(" ine ", " one ")}</text>", true)
            }
        })
        try {
            replayPublicCandidateSentence(replay)
            replay.type(".")
            replay.advance(150)
            assertTrue(entered.await(2, TimeUnit.SECONDS))
            assertEquals("The ine you made was too roght.", edit.text.toString())
            release.countDown()
            ReflectionHelpers.getField<Lazy<ExecutorService>>(service, "sentenceExecutor\$delegate").value.submit {}.get(5, TimeUnit.SECONDS)
            settle()
            assertEquals("The one you made was too roght.", edit.text.toString())
        } finally { release.countDown() }
    }

    @Test fun blankEditorsNeverShowModelRolePredictionsOrAcceptThemOnSpace() {
        for (blank in listOf("", " ", "\n")) {
            field(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_DONE, blank)
            update(); settle(); update()
            assertTrue(dock.keyStripChoices.all { it.shortcut }, "only an empty field's shortcuts: ${dock.keyStripChoices}")
            type(" "); settle()
            assertEquals(blank + " ", edit.text.toString())
        }
        field(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_DONE)
        type("hello "); settle()
        assertEquals("world", dock.keySuggestions.first())
        field(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_DONE)
        update(); settle(); update()
        assertTrue(dock.keyStripChoices.all { it.shortcut }, "new blank editor clears old predictions")
    }

    @Test fun typingDiagnosticsExcludePrivateAndNonLearningFields() {
        val sink = ReflectionHelpers.getField<TypingDiagnostics>(service, "typingDiagnostics")
        assertFalse(sink.enabled)
        sink.enabled = true
        val fields = listOf(
            (InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD) to EditorInfo.IME_ACTION_DONE,
            (InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS) to EditorInfo.IME_ACTION_DONE,
            InputType.TYPE_CLASS_TEXT to (EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING),
        )
        for ((type, options) in fields) {
            field(type, options)
            type("teh ")
            assertTrue(sink.totals().events.isEmpty())
            assertTrue(sink.totals().timings.isEmpty())
        }
        field(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_DONE)
        type("teh")
        assertTrue(sink.totals().timings.isNotEmpty())
    }

    @Test fun anOptedInTouchReportsOnlyAggregateStageAndFrameBuckets() {
        val replay = TouchReplay()
        ReflectionHelpers.setField(service, "tapDecodingEnabled", true)
        val sink = ReflectionHelpers.getField<TypingDiagnostics>(service, "typingDiagnostics").apply { enabled = true }
        replay.type("teh")
        val bitmap = android.graphics.Bitmap.createBitmap(dock.width, dock.height, android.graphics.Bitmap.Config.ARGB_8888)
        dock.draw(android.graphics.Canvas(bitmap))
        val beforeSpace = sink.totals()
        assertTrue(TypingDiagnostics.Timing.KEYBOARD in beforeSpace.timings)
        assertTrue(TypingDiagnostics.Timing.EDITOR in beforeSpace.timings)
        assertTrue(TypingDiagnostics.Timing.FRAME in beforeSpace.timings)
        assertTrue(TypingDiagnostics.Event.STRIP_AUTOMATIC in beforeSpace.events)
        replay.type(" ")
        assertEquals("the ", edit.text.toString())
        assertEquals(1, sink.totals().events[TypingDiagnostics.Event.ACCEPTED_SPACE])
        val text = java.io.StringWriter()
        ReflectionHelpers.callInstanceMethod<Unit>(service, "dump",
            ReflectionHelpers.ClassParameter.from(java.io.FileDescriptor::class.java, java.io.FileDescriptor()),
            ReflectionHelpers.ClassParameter.from(java.io.PrintWriter::class.java, java.io.PrintWriter(text)),
            ReflectionHelpers.ClassParameter.from(Array<String>::class.java, arrayOf("typing-diagnostics")))
        assertTrue("ACCEPTED_SPACE=1" in text.toString())
        assertFalse("teh" in text.toString())
        assertFalse("the " in text.toString())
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

    /** The period tapped again, straight after: ! then ? then back to a period; anything between and it's a new one. */
    @Test fun repeatTapsOnThePeriodCycleItsMark() {
        type("wow"); settle()
        type("."); settle()
        assertEquals("wow.", edit.text.toString())
        type("."); settle()
        assertEquals("wow!", edit.text.toString())
        type("."); settle()
        assertEquals("wow?", edit.text.toString())
        type("."); settle()
        assertEquals("wow.", edit.text.toString())
        update()
        assertTrue(!dock.keyCycle, "a tapped period leaves ⋮ the menu")
        // a letter between: a new period, and ⌫ between: the period tapped next is a plain one too
        type(" 3.5."); settle()
        assertEquals("wow. 3.5.", edit.text.toString())
        service.onKey(Bar.Key.DELETE, false); settle()
        type("."); settle()
        assertTrue(edit.text.endsWith(".") && '!' !in edit.text && '?' !in edit.text, "after ⌫ the period is a plain one: ${edit.text}")
    }

    /** The comma tapped again, straight after: ; then : then back to a comma, and it never turns into a period's marks. */
    @Test fun repeatTapsOnTheCommaCycleItsMark() {
        type("so"); settle()
        type(","); settle()
        assertEquals("so,", edit.text.toString())
        type(","); settle()
        assertEquals("so;", edit.text.toString())
        type(","); settle()
        assertEquals("so:", edit.text.toString())
        type(","); settle()
        assertEquals("so,", edit.text.toString())
        // the period after a comma is its own mark, and the comma after a period too
        type("."); settle()
        assertEquals("so,.", edit.text.toString())
        type(","); settle()
        assertEquals("so,.,", edit.text.toString())
        // a word between: a new comma
        type(" a,"); settle()
        assertEquals("so,., a,", edit.text.toString())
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
        // This legacy helper injects plain text for Space and therefore has no measured boundary.
        // Keep it as the rollback-path regression; tap-aware joins are covered by TouchReplay.
        ReflectionHelpers.setField(service, "tapDecodingEnabled", false)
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
        // "q" leaves no word near "tehq" ("tehx" would be "tech" now), so nothing should be pending
        for (next in listOf("q", " ")) {
            field(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_DONE)
            previewEntered = CountDownLatch(1); previewRelease = CountDownLatch(1)
            type("teh")
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(120))
            assertTrue(previewEntered!!.await(2, TimeUnit.SECONDS))
            type(next)
            previewRelease!!.countDown(); settle()
            assertEquals(if (next == "q") "tehq" else "the ", edit.text.toString())
            assertFalse(dock.keyCorrectionPending)
            assertFalse(highlighted())
        }
    }
}
