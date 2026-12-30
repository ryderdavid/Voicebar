package com.ryderdavid.voicebar

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.inputmethod.EditorInfo
import androidx.test.core.app.ApplicationProvider
import com.ryderdavid.voicebar.voice.KeyGrid
import com.ryderdavid.voicebar.voice.Tap
import com.ryderdavid.voicebar.voice.TapEvidence
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class PopKeysTest {
    private val out = mutableListOf<String>()
    private val pending = mutableListOf<Runnable>()
    private var closed = false
    private val haptics = mutableListOf<Int>()
    private var invalidations = 0
    private val swipes = mutableListOf<Triple<List<com.ryderdavid.voicebar.swipe.SwipeDecoder.Point>, FloatArray, Int>>()
    private val swipeApostrophes = mutableListOf<Boolean>()
    private lateinit var keys: PopKeys
    private var height = PopKeys.DEFAULT_HEIGHT_DP
    private val resizes = mutableListOf<Pair<Float, Boolean>>()
    private val letterTaps = mutableListOf<com.ryderdavid.voicebar.voice.Tap>()
    private val evidence = mutableListOf<TapEvidence>()
    private val acceptedChoices = mutableListOf<StripChoice>()
    private var lastGrid: com.ryderdavid.voicebar.voice.KeyGrid? = null
    private var selection = false
    private val emojiSet by lazy { EmojiSet.parse(java.io.File("src/main/assets/emoji/emoji.tsv").readLines().asSequence()) }
    private val emojiStore = HashMap<String, String>()
    private val memory = EmojiMemory({ emojiStore[it] }, { k, v -> emojiStore[k] = v })

    @Before fun setUp() {
        keys = PopKeys(object : PopKeys.Host {
            override fun dp(v: Float) = v
            override fun post(r: Runnable, delayMs: Long) { pending += r }
            override fun cancel(r: Runnable) { pending.remove(r) }
            override fun invalidate() { invalidations++ }
            override fun haptic(type: Int) { haptics += type }
            override fun type(text: String) { out += text }
            override fun typeTap(text: String, evidence: TapEvidence) {
                this@PopKeysTest.evidence += evidence
                super.typeTap(text, evidence)
            }
            override fun key(key: Bar.Key, repeat: Boolean) { out += if (repeat) "$key+" else key.name }
            override fun suggest(word: String) { out += "suggest:$word" }
            override fun suggest(choice: StripChoice) { acceptedChoices += choice }
            override fun voice() { out += "voice" }
            override fun close() { closed = true }
            override fun menu(anchor: android.graphics.RectF) { out += "menu" }
            override fun gboard() { out += "gboard" }
            override fun swipe(points: List<com.ryderdavid.voicebar.swipe.SwipeDecoder.Point>, keys: FloatArray, caps: Int, apostrophe: Boolean) {
                swipes += Triple(points, keys, caps); swipeApostrophes += apostrophe
            }
            override fun cycle() { out += "cycle" }
            override fun report() { out += "report" }
            override fun stickStart() { out += "stick:start" }
            override fun stickStep(cols: Int, lines: Int, selecting: Boolean) { out += "stick:$cols,$lines${if (selecting) ",sel" else ""}" }
            override fun stickTap() { out += "stick:tap" }
            override fun stickSelect() { out += "stick:select" }
            override fun stickEnd() { out += "stick:end" }
            override fun edit(action: Bar.EditAction) { out += "edit:$action" }
            override fun hasSelection() = selection
            override fun canPaste() = true
            override fun emoji() = emojiSet
            override fun emojiMemory() = memory
            override fun letterTap(tap: com.ryderdavid.voicebar.voice.Tap, grid: com.ryderdavid.voicebar.voice.KeyGrid) { letterTaps += tap; lastGrid = grid }
            override fun keysHeight() = height
            override fun resizeTo(dp: Float, done: Boolean) { height = dp; resizes += dp to done }
            override fun handChanged(hand: PopKeys.Hand?) { out += "hand:$hand" }
            override fun offer(yes: Boolean) { out += "offer:$yes" }
        })
        keys.layout(RectF(0f, -230f, 440f, 50f))
    }

    /** Fires what's waiting (a hold, a repeat), as time passing would. */
    private fun elapse() { val now = pending.toList(); pending.clear(); now.forEach { it.run() } }

    private fun center(r: RectF) = r.centerX() to r.centerY()
    private fun tap(label: String, id: Int = 0) {
        val (x, y) = center(assertNotNull(keys.testKey(label), "$label is on the keyboard"))
        keys.down(id, x, y); keys.up(id, x, y)
    }
    private fun tapKind(kind: PopKeys.Kind) {
        val (x, y) = center(keys.testKind(kind)!!)
        keys.down(0, x, y); keys.up(0, x, y)
    }

    @Test fun microphoneStaysBesideSuggestionsAndOffers() {
        for (hand in listOf(null, PopKeys.Hand.LEFT, PopKeys.Hand.RIGHT)) {
            keys.hand = hand
            for (offer in listOf(null, "Always use this word?")) {
                keys.offer = offer
                val r = keys.testVoiceButton
                assertTrue(r.left >= keys.testSlot(2).right)
                keys.down(0, r.centerX(), r.centerY())
                keys.up(0, r.centerX(), r.centerY())
                assertEquals("voice", out.last())
            }
        }
        assertEquals(6, out.size)
    }

    @Test fun microphoneDragAwayOrCancelDoesNotStartRecording() {
        val r = keys.testVoiceButton
        keys.down(0, r.centerX(), r.centerY())
        keys.up(0, r.left - 20f, r.centerY())
        keys.down(0, r.centerX(), r.centerY())
        keys.cancel()
        keys.up(0, r.centerX(), r.centerY())
        assertTrue(out.isEmpty())
    }

    @Test fun keyCornersFollowTheKeyboardsWidthAsGboardsDo() {
        assertEquals(6f, PopKeys.keyRadiusDp(360f))
        assertEquals(8f, PopKeys.keyRadiusDp(411f))
        assertEquals(10f, PopKeys.keyRadiusDp(704f))
        assertEquals(12f, PopKeys.keyRadiusDp(900f))
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun withTheKeysTouchEffectsOnAKeyLetGoSpringsBackAndThenRestsExactly() {
        val source = Palette(ApplicationProvider.getApplicationContext())
        val key = assertNotNull(keys.testKey("e"))
        val (x, y) = center(key)
        fun frame(): Bitmap = Bitmap.createBitmap(440, 320, Bitmap.Config.ARGB_8888).also { bitmap ->
            val canvas = Canvas(bitmap); canvas.translate(0f, 260f); keys.draw(canvas, source, 1f)
        }
        val rest = frame()
        keys.texture.enabled = true
        try {
            keys.down(0, x, y); frame()
            keys.up(0, x, y)
            val before = invalidations
            SystemClock.sleep(30)
            assertTrue(!rest.sameAs(frame()), "just let go, the key is still on its way back")
            assertTrue(invalidations > before, "and asks for the next frame itself")
            SystemClock.sleep(1500)
            frame()
            assertTrue(rest.sameAs(frame()), "then it rests exactly as before")
        } finally { keys.texture.enabled = false; keys.texture.clear() }
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun aTapDrawsTheFullPressAndPreviewImmediatelyAndClearsBothWithoutExtraFrames() {
        val source = Palette(ApplicationProvider.getApplicationContext())
        val palette = Palette.keyboardPalette(source)
        val key = assertNotNull(keys.testKey("e"))
        val (x, y) = center(key)
        val topInset = 260f
        fun frame(): Bitmap = Bitmap.createBitmap(440, 320, Bitmap.Config.ARGB_8888).also { bitmap ->
            val canvas = Canvas(bitmap)
            canvas.translate(0f, topInset)
            keys.draw(canvas, source, 1f)
        }

        val rest = frame()
        val beforeTap = invalidations
        keys.down(0, x, y)
        assertEquals(listOf(HapticFeedbackConstants.KEYBOARD_TAP), haptics)
        assertTrue(out.isEmpty())
        assertEquals(beforeTap + 1, invalidations)
        val pressed = frame()
        val pressedFill = KeyContrast.resolve(palette.pressed, palette.onPressed, palette.disc).fill
        assertEquals(pressedFill, pressed.getPixel(x.toInt(), (y + 13f + topInset).toInt()))
        assertEquals(palette.bloomKey, pressed.getPixel(x.toInt(), (key.top - 14f + topInset).toInt()))
        SystemClock.sleep(16)
        assertTrue(pressed.sameAs(frame()), "the held key and preview are already at their final appearance")
        assertEquals(beforeTap + 1, invalidations)

        keys.up(0, x, y)
        assertEquals(listOf("e"), out)
        assertEquals(listOf(HapticFeedbackConstants.KEYBOARD_TAP), haptics)
        assertTrue(rest.sameAs(frame()), "the first frame after release has neither the press nor the preview")
        SystemClock.sleep(16)
        assertTrue(rest.sameAs(frame()))
        assertEquals(beforeTap + 2, invalidations)
        assertTrue(pending.isEmpty(), "letting go cancels the hold and leaves no callbacks")

        keys.down(0, x, y)
        assertTrue(pressed.sameAs(frame()))
        keys.cancel()
        assertTrue(rest.sameAs(frame()), "the first frame after cancellation is also at rest")
        assertEquals(beforeTap + 4, invalidations)
        assertTrue(pending.isEmpty())
        assertEquals(listOf("e"), out)
    }

    @Test fun lettersTypeAndShiftCapitalizesOnce() {
        tap("h"); tap("i")
        tapKind(PopKeys.Kind.SHIFT)
        tap("o"); tap("k")
        assertEquals(listOf("h", "i", "O", "k"), out)
    }

    @Test fun doubleTapShiftLocksCaps() {
        tapKind(PopKeys.Kind.SHIFT); tapKind(PopKeys.Kind.SHIFT)
        assertEquals(PopKeys.Shift.LOCK, keys.shift)
        tap("o"); tap("k")
        assertEquals(listOf("O", "K"), out)
        android.os.SystemClock.sleep(PopKeys.DOUBLE_TAP_MS + 50) // a single tap, not a third of a double
        tapKind(PopKeys.Kind.SHIFT)
        tap("o")
        assertEquals("o", out.last())
    }

    @Test fun theFieldsCapitalComesAndTappingShiftTurnsItOff() {
        keys.autoCap = true
        tap("t")
        assertEquals("T", out.last())
        android.os.SystemClock.sleep(PopKeys.DOUBLE_TAP_MS + 50)
        tapKind(PopKeys.Kind.SHIFT)
        tap("t")
        assertEquals("t", out.last(), "shift turned the field's capital off")
        keys.autoCap = false
        keys.autoCap = true
        tap("t")
        assertEquals("T", out.last(), "a new sentence asks again")
    }

    @Test fun holdingThePeriodOffersTheEllipsis() {
        val (x, y) = center(keys.testKey(".")!!)
        keys.down(0, x, y)
        elapse()
        assertEquals(1, assertNotNull(keys.testChoices(0)).size, "just the ellipsis")
        keys.up(0, x, y)
        assertEquals(listOf("…"), out)
    }

    @Test fun holdingALetterOffersItsNumberAndAccentsAndSlidingPicksOne() {
        val (x, y) = center(keys.testKey("e")!!)
        keys.down(0, x, y)
        elapse()
        val choices = assertNotNull(keys.testChoices(0))
        assertEquals("3èéêëēęė".length, choices.size)
        // let go where it opened: the first choice (the number)
        keys.up(0, x, y)
        assertEquals(listOf("3"), out)
        // again, sliding to é
        keys.down(1, x, y)
        elapse()
        val r = keys.testChoices(1)!![2]
        keys.move(1, r.centerX(), r.centerY())
        keys.up(1, r.centerX(), r.centerY())
        assertEquals(listOf("3", "é"), out)
    }

    /** Holding q, r or t: its number first, then / ~ ` (marked faintly in the key's other corner). */
    @Test fun holdingQRTPOffersSlashTildeBacktickAndDegreeAfterTheNumber() {
        for ((letter, symbol) in listOf("q" to "/", "r" to "~", "t" to "`", "p" to "°")) {
            out.clear()
            val (x, y) = center(keys.testKey(letter)!!)
            keys.down(0, x, y); elapse()
            val choices = assertNotNull(keys.testChoices(0))
            assertEquals(2, choices.size, letter)
            keys.up(0, x, y)
            keys.down(1, x, y); elapse()
            // the number stays under the finger; the symbol is the other slot (left of it on p, at the edge)
            val r = keys.testChoices(1)!!.maxBy { kotlin.math.abs(it.centerX() - x) }
            keys.move(1, r.centerX(), r.centerY()); keys.up(1, r.centerX(), r.centerY())
            assertEquals(listOf("1234567890"["qwertyuiop".indexOf(letter)].toString(), symbol), out, letter)
        }
    }

    @Test fun everyTopRowHoldDefaultsToNumberDespiteFingerJitterAtEveryWidth() {
        for (width in listOf(300f, 440f, 750f)) for (hand in listOf(null, PopKeys.Hand.LEFT, PopKeys.Hand.RIGHT)) {
            keys.hand = hand
            keys.layout(RectF(0f, -230f, width, 50f))
            for ((i, letter) in "qwertyuiop".withIndex()) {
                val (x, y) = center(keys.testKey(letter.toString())!!)
                keys.down(0, x, y); elapse()
                keys.move(0, x + 1f, y)
                keys.up(0, x + 1f, y)
                assertEquals("1234567890"[i].toString(), out.last(), "$letter at $width/$hand")
            }
        }
    }

    @Test fun theLowerRowsHoldGboardsSymbolsFirstThenAccents() {
        for ((letter, symbol) in "asdfghjklzxcvbnm".zip("@#\$_&-+()*\"':;!?")) {
            val (x, y) = center(keys.testKey(letter.toString())!!)
            keys.down(0, x, y); elapse()
            keys.move(0, x + 1f, y)
            keys.up(0, x + 1f, y)
            assertEquals(symbol.toString(), out.last(), "$letter held")
        }
        // the accents still follow the symbol: a's à is next to its @
        val (ax, ay) = center(keys.testKey("a")!!)
        keys.down(0, ax, ay); elapse()
        assertEquals("@àáâäæãåā".length, keys.testChoices(0)!!.size)
        val r = keys.testChoices(0)!![1]
        keys.move(0, r.centerX(), r.centerY()); keys.up(0, r.centerX(), r.centerY())
        assertEquals("à", out.last())
    }

    @Test fun slidingToAnAccentAndBackToTheHeldKeyRestoresTheNumber() {
        val (x, y) = center(keys.testKey("o")!!)
        keys.down(0, x, y); elapse()
        val accent = keys.testChoices(0)!!.first()
        keys.move(0, accent.centerX(), accent.centerY())
        keys.move(0, x + 1f, y)
        keys.up(0, x + 1f, y)
        assertEquals(listOf("9"), out)
    }

    @Test fun aHeldSymbolsAlternateKeepsTheSymbolPage() {
        tap("?123")
        val (x, y) = center(keys.testKey("!")!!)
        keys.down(0, x, y); elapse(); keys.up(0, x, y)
        assertEquals(listOf("¡"), out)
        assertEquals(PopKeys.Page.NUMBERS, keys.page, "voicebar-o0ik: symbols keep their page, as in Gboard")
    }

    /** voicebar-o0ik: a symbol tapped on either symbol page keeps it up; ABC goes back. */
    @Test fun aTappedSymbolKeepsItsPage() {
        tap("?123")
        tap("$")
        assertEquals(PopKeys.Page.NUMBERS, keys.page)
        tap("=\\<")
        tap("€")
        assertEquals(PopKeys.Page.SYMBOLS, keys.page)
        tap("?123"); tap(",")
        assertEquals(PopKeys.Page.NUMBERS, keys.page)
        assertEquals(listOf("$", "€", ","), out)
        tap("ABC")
        assertEquals(PopKeys.Page.LETTERS, keys.page)
        tap("a")
        assertEquals(listOf("$", "€", ",", "a"), out)
    }

    @Test fun backspaceDeletesOnTheWayDownAndRepeatsWhileHeld() {
        val (x, y) = center(keys.testKind(PopKeys.Kind.BACK)!!)
        keys.down(0, x, y)
        assertEquals(listOf("DELETE"), out)
        elapse(); elapse(); elapse()
        keys.up(0, x, y)
        assertTrue(out.count { it == "DELETE+" } >= 2, "repeats: $out")
        val n = out.size
        elapse()
        assertEquals(n, out.size, "letting go stops it")
    }

    @Test fun atSpacesBorderTheWordsEndDecidesAndTheMiddlesNeverMove() {
        val space = keys.testKind(PopKeys.Kind.SPACE)!!
        // a bottom-row letter over space
        val l = "zxcvbnm".map { it.toString() }.map { it to keys.testKey(it)!! }.first { (_, r) -> r.centerX() > space.left && r.centerX() < space.right }
        val (label, r) = l
        val x = r.centerX()
        fun tapAt(y: Float): String { out.clear(); keys.down(0, x, y); keys.up(0, x, y); return out.single() }
        // mid-word ("ignor"): space's upper edge is the letter
        keys.letterOdds = odds(label[0]); keys.spaceOdds = 0.001f
        assertEquals(label, tapAt(space.top + 3f), "mid-word, space's top edge")
        assertEquals(" ", tapAt(space.centerY()), "space's middle is still space")
        // after a finished word ("the"): the letter's lower edge is space
        keys.letterOdds = odds('e'); keys.spaceOdds = 0.8f
        assertEquals(" ", tapAt(r.bottom - 2f), "after a word, the letter's bottom edge")
        assertEquals(label, tapAt(r.centerY()), "the letter's middle is still the letter")
        // no word: by place, as before (the strip at space's top is the letter, below it space)
        keys.spaceOdds = null
        assertEquals(label, tapAt(r.bottom - 2f))
        assertEquals(" ", tapAt(space.top + 10f))
    }

    @Test fun aQuickFlickRightOnSpacePutsInTheNextWordButAHeldSlideMovesTheCursor() {
        val (x, y) = center(keys.testKind(PopKeys.Kind.SPACE)!!)
        keys.suggestions = listOf("world", "there", "again")
        // quick, right: the strip's middle word
        keys.down(0, x, y, time = 1000L); keys.move(0, x + 20f, y, 1050L); keys.move(0, x + 40f, y, 1100L); keys.up(0, x + 40f, y, 1150L)
        assertEquals(listOf("suggest:world"), out)
        // held, then slid: the cursor, from where the finger came down
        out.clear()
        keys.down(0, x, y, time = 2000L); keys.move(0, x + 40f, y, 2400L); keys.up(0, x + 40f, y, 2450L)
        assertTrue(out.isNotEmpty() && out.all { it == "RIGHT+" }, "$out")
        // a quick slide left is still the cursor
        out.clear()
        keys.down(0, x, y, time = 3000L); keys.move(0, x - 40f, y, 3050L); keys.up(0, x - 40f, y, 3100L)
        assertTrue(out.isNotEmpty() && out.all { it == "LEFT+" }, "$out")
        // a short drift as it lifts is a space
        out.clear()
        keys.down(0, x, y, time = 4000L); keys.move(0, x + 10f, y, 4050L); keys.up(0, x + 10f, y, 4100L)
        assertEquals(listOf(" "), out)
        // while the strip is asking something, there's no word to flick in: the cursor moves
        out.clear()
        keys.offer = "teh"
        keys.down(0, x, y, time = 5000L); keys.move(0, x + 40f, y, 5050L); keys.up(0, x + 40f, y, 5100L)
        assertTrue(out.isNotEmpty() && out.all { it == "RIGHT+" }, "$out")
    }

    @Test fun slidingOnSpaceMovesTheCursorInsteadOfTypingASpace() {
        val (x, y) = center(keys.testKind(PopKeys.Kind.SPACE)!!)
        keys.down(0, x, y)
        keys.move(0, x + 40f, y)
        keys.up(0, x + 40f, y)
        assertTrue(out.isNotEmpty() && out.all { it == "RIGHT+" }, "$out")
        out.clear()
        keys.down(0, x, y); keys.up(0, x, y)
        assertEquals(listOf(" "), out)
    }

    @Test fun aSecondThumbTypesTheFirstThumbsKeyAtOnce() {
        val (ax, ay) = center(keys.testKey("a")!!)
        val (lx, ly) = center(keys.testKey("l")!!)
        keys.down(0, ax, ay)
        keys.down(1, lx, ly)
        assertEquals(listOf("a"), out, "a goes in as l comes down")
        keys.up(0, ax, ay)
        keys.up(1, lx, ly)
        assertEquals(listOf("a", "l"), out)
    }

    @Test fun theBestSuggestionSitsInTheMiddle() {
        keys.suggestions = listOf("the", "they", "them")
        val mid = keys.testSlot(1)
        keys.down(0, mid.centerX(), mid.centerY()); keys.up(0, mid.centerX(), mid.centerY())
        val left = keys.testSlot(0)
        keys.down(0, left.centerX(), left.centerY()); keys.up(0, left.centerX(), left.centerY())
        assertEquals(listOf("suggest:the", "suggest:they"), out)
    }

    @Test fun pullingTheHandleDownClosesItAndATapDoesNot() {
        val h = keys.testHandle
        keys.down(0, h.centerX(), h.centerY()); keys.up(0, h.centerX(), h.centerY())
        assertFalse(closed, "a tap on the handle leaves it open")
        assertEquals(1, haptics.size, "grabbing the handle ticks")
        // a short pull eases back
        keys.down(0, h.centerX(), h.centerY()); keys.move(0, h.centerX(), h.centerY() + 30f)
        assertEquals(30f, keys.pull)
        keys.up(0, h.centerX(), h.centerY() + 30f)
        assertFalse(closed)
        repeat(20) { elapse() }
        assertEquals(0f, keys.pull)
        // never above where it sits
        keys.down(0, h.centerX(), h.centerY()); keys.move(0, h.centerX(), h.centerY() - 40f)
        assertEquals(0f, keys.pull)
        keys.up(0, h.centerX(), h.centerY() - 40f)
        // a long one closes it, and other fingers wait while it's pulled
        keys.down(0, h.centerX(), h.centerY()); keys.move(0, h.centerX(), h.centerY() + 40f)
        val (x, y) = center(keys.testKey("h")!!)
        keys.down(1, x, y); keys.up(1, x, y)
        keys.move(0, h.centerX(), h.centerY() + 80f); keys.up(0, h.centerX(), h.centerY() + 80f)
        assertTrue(closed)
        assertEquals(emptyList(), out)
    }

    @Test fun holdingTheHandleStillMakesItAGripThatSetsTheHeight() {
        val h = keys.testHandle
        keys.down(0, h.centerX(), h.centerY())
        // a tremor while it's held isn't a pull
        keys.move(0, h.centerX(), h.centerY() + 3f)
        elapse()
        assertTrue(keys.resizing)
        assertEquals(android.view.HapticFeedbackConstants.LONG_PRESS, haptics.last(), "a firm tick: it's the grip")
        assertEquals(0f, keys.pull, "the panel is back where it sits")
        // up is taller, from where the finger was when it took
        keys.move(0, h.centerX(), h.centerY() + 3f - 40f)
        assertEquals(274f to false, resizes.last())
        // near the default it catches there, with a tick
        val ticks = haptics.size
        keys.move(0, h.centerX(), h.centerY() + 3f + 4f)
        assertEquals(234f, height)
        assertEquals(ticks + 1, haptics.size)
        assertEquals(android.view.HapticFeedbackConstants.CLOCK_TICK, haptics.last())
        // down far past the bottom: the least it goes, and it never closes
        keys.move(0, h.centerX(), h.centerY() + 300f)
        assertEquals(PopKeys.MIN_HEIGHT_DP, height)
        keys.up(0, h.centerX(), h.centerY() + 300f)
        assertEquals(PopKeys.MIN_HEIGHT_DP to true, resizes.last(), "let go: kept")
        assertFalse(closed)
        assertFalse(keys.resizing)
        assertEquals(emptyList(), out)
    }

    @Test fun movingTheHandleBeforeTheHoldIsAPullNotAGrip() {
        val h = keys.testHandle
        keys.down(0, h.centerX(), h.centerY())
        keys.move(0, h.centerX(), h.centerY() + 20f)
        elapse()
        assertFalse(keys.resizing)
        assertEquals(20f, keys.pull)
        keys.up(0, h.centerX(), h.centerY() + 20f)
        assertTrue(resizes.isEmpty())
        assertFalse(closed)
    }

    @Test fun aResizeCutShortKeepsItsHeight() {
        val h = keys.testHandle
        keys.down(0, h.centerX(), h.centerY()); elapse()
        keys.move(0, h.centerX(), h.centerY() - 30f)
        keys.cancel()
        assertEquals(264f to true, resizes.last())
        assertFalse(keys.resizing)
    }

    @Test fun theGripsHeightIsWholeCaughtAtTheDefaultAndInRange() {
        val range = PopKeys.MIN_HEIGHT_DP..PopKeys.MAX_HEIGHT_DP
        assertEquals(234f, PopKeys.gripHeight(200f, 30f, range))
        assertEquals(241f, PopKeys.gripHeight(234f, 7.4f, range))
        assertEquals(PopKeys.MAX_HEIGHT_DP, PopKeys.gripHeight(300f, 90f, range))
        assertEquals(PopKeys.MIN_HEIGHT_DP, PopKeys.gripHeight(200f, -90f, range))
        assertEquals("Default", PopKeys.gripLabel(234f))
        assertEquals("120%", PopKeys.gripLabel(281f))
    }

    @Test fun aQuickFlickOfTheHandleClosesIt() {
        val h = keys.testHandle
        val t0 = android.os.SystemClock.uptimeMillis()
        keys.down(0, h.centerX(), h.centerY())
        keys.move(0, h.centerX(), h.centerY() + 10f, t0 + 20)
        keys.move(0, h.centerX(), h.centerY() + 30f, t0 + 40)
        keys.up(0, h.centerX(), h.centerY() + 30f, t0 + 45)
        assertTrue(closed)
    }

    @Test fun enterIsTheFieldsAction() {
        keys.enterAction = EditorInfo.IME_ACTION_SEND
        tapKind(PopKeys.Kind.ENTER)
        assertEquals(listOf("ENTER"), out)
    }

    @Test fun theCommaHoldOffersEmojiAnIssueAndTheMenuAndTheSymbolsKeepTheirMenuKey() {
        assertNull(keys.testKind(PopKeys.Kind.MENU))
        val comma = keys.testKey(",")!!
        val (x, y) = center(comma)
        keys.down(0, x, y)
        elapse()
        assertEquals(emptyList(), out, "holding alone does nothing yet")
        val (smiley, issue, menu) = keys.testChoices(0)!!.also { assertEquals(3, it.size) }
        assertTrue(issue.bottom <= comma.top && issue.centerX() == comma.centerX(), "filing an issue above the comma: $issue $comma")
        assertTrue(smiley.right == issue.left && smiley.centerY() == issue.centerY(), "the smiley to its left: $smiley $issue")
        assertTrue(menu.centerX() == comma.centerX() && menu.centerY() == comma.centerY(), "the menu on the key: $menu $comma")
        keys.cancel()
        assertEquals(emptyList(), out, "cancelling the hold selects nothing")

        slideCommaTo(1)
        assertEquals(listOf("report"), out, "onto the bug: an issue")
        assertFalse(closed)
        out.clear()
        slideCommaTo(2)
        assertEquals(listOf("menu"), out, "on the key: the menu")
        tapKind(PopKeys.Kind.PAGE)
        tapKind(PopKeys.Kind.MENU)
        val (mx, my) = center(keys.testKind(PopKeys.Kind.MENU)!!)
        keys.down(0, mx, my); elapse(); keys.up(0, mx, my)
        assertEquals(listOf("menu", "menu", "gboard"), out)
    }

    @Test fun holdingTheCommaAndLettingGoOpensTheMenu() {
        val (x, y) = center(keys.testKey(",")!!)
        keys.down(0, x, y); elapse(); keys.move(0, x + 3f, y - 2f); keys.up(0, x + 3f, y - 2f)
        assertEquals(listOf("menu"), out)
    }

    /** A short slide is enough: the way it goes picks the side, short of the icon itself. */
    @Test fun afterTheCommaHoldTheWayTheFingerSlidesPicks() {
        val (x, y) = center(keys.testKey(",")!!)
        fun slide(dx: Float, dy: Float) { keys.down(0, x, y); elapse(); keys.move(0, x + dx, y + dy); keys.up(0, x + dx, y + dy) }
        slide(4f, -30f)
        assertEquals(listOf("report"), out, "up: an issue")
        slide(0f, -20f)
        assertEquals(listOf("report", "report"), out, "also while still on the key")
        out.clear()
        slide(0f, 30f)
        assertEquals(emptyList(), out, "down: nothing")
        assertEquals(PopKeys.Page.LETTERS, keys.page)
        slide(-30f, 6f)
        assertEquals(PopKeys.Page.EMOJI, keys.page, "left: the emoji")
        assertEquals(emptyList(), out, "and no comma typed")
    }

    @Test fun aQuickSwipeLeftOffTheCommaOpensEmojiWithoutTheHold() {
        val (x, y) = center(keys.testKey(",")!!)
        fun quick(dx: Float, dy: Float) { keys.down(0, x, y); keys.move(0, x + dx, y + dy); keys.up(0, x + dx, y + dy) }
        quick(-8f, 0f)
        assertEquals(listOf(","), out, "a tap that rolls a little is still a comma")
        quick(-30f, 5f)
        assertEquals(PopKeys.Page.EMOJI, keys.page)
        assertEquals(listOf(","), out, "no second comma")
    }

    private fun slideCommaTo(index: Int) {
        val (x, y) = center(keys.testKey(",")!!)
        keys.down(0, x, y)
        elapse()
        val choice = keys.testChoices(0)!![index]
        keys.move(0, choice.centerX(), choice.centerY())
        keys.up(0, choice.centerX(), choice.centerY())
    }

    /** A finger down on [word]'s first letter, through each of its letters (' is a dip to the comma), and up on the last. */
    private fun swipeThrough(word: String) {
        val pts = word.map { center(keys.testKey(if (it == '\'') "," else it.toString())!!) }
        keys.down(0, pts[0].first, pts[0].second)
        var time = 1000L
        for ((a, b) in pts.zipWithNext()) for (i in 1..6) {
            time += 16
            keys.move(0, a.first + (b.first - a.first) * i / 6, a.second + (b.second - a.second) * i / 6, time)
        }
        keys.up(0, pts.last().first, pts.last().second, time + 16)
    }

    @Test fun slidingAcrossLettersIsASwipeInTheLetterRowsFrame() {
        swipeThrough("hello")
        assertEquals(emptyList(), out, "nothing typed key by key")
        val (points, keyCenters, caps) = swipes.single()
        assertEquals(0, caps)
        assertTrue(points.size > 20)
        assertTrue(points.all { it.x in -0.05f..1.05f && it.y in -0.05f..1.05f }, "in the letter rows' frame")
        // q's center is near the top left, m's in the bottom row; h at the middle row
        assertTrue(keyCenters[2 * ('q' - 'a')] < 0.1f && keyCenters[2 * ('q' - 'a') + 1] < 0.25f)
        assertTrue(keyCenters[2 * ('m' - 'a') + 1] > 0.75f)
        assertTrue(kotlin.math.abs(points.first().y - 0.5f) < 0.1f, "starts on h, in the middle row")
    }

    @Test fun aSwipeCarriesTheCapitalAndATapOrANeighborStaysATap() {
        tapKind(PopKeys.Kind.SHIFT)
        swipeThrough("then")
        assertEquals(1, swipes.single().third)
        assertEquals(PopKeys.Shift.OFF, keys.shift, "one capital, used")
        // a slide onto the next key is that key, not a swipe
        val (ax, ay) = center(keys.testKey("a")!!)
        val (sx, sy) = center(keys.testKey("s")!!)
        keys.down(0, ax, ay); keys.move(0, sx, sy); keys.up(0, sx, sy)
        assertEquals(listOf("s"), out)
        assertEquals(1, swipes.size)
        keys.swipeEnabled = false
        swipeThrough("hello")
        assertEquals(1, swipes.size, "swiping off: no swipe")
    }

    @Test fun whileSwipingTheCommaIsTheApostropheAndItsDetourIsCut() {
        swipeThrough("hello")
        assertEquals(listOf(false), swipeApostrophes, "no apostrophe: no dip to the comma")
        swipeThrough("don't")
        assertEquals(listOf(false, true), swipeApostrophes)
        assertEquals(emptyList(), out, "nothing typed key by key: no comma")
        val points = swipes.last().first
        // the trip down to ?123 and back is gone: the path stays in the letter rows, from d to t
        assertTrue(points.all { it.y < 1.05f }, "nothing below the letter rows: ${points.maxOf { it.y }}")
        val centers = swipes.last().second
        assertTrue(kotlin.math.abs(points.last().x - centers[2 * ('t' - 'a')]) < 0.02f && kotlin.math.abs(points.last().y - centers[2 * ('t' - 'a') + 1]) < 0.05f, "ends on t")
        assertTrue(kotlin.math.abs(points.first().x - centers[2 * ('d' - 'a')]) < 0.02f, "starts on d")
        // ?123 isn't the apostrophe (a swipe out to it is none), and a tap on the comma still types one
        val (dx, dy) = center(keys.testKey("d")!!)
        val (px, py) = center(keys.testKind(PopKeys.Kind.PAGE)!!)
        keys.down(0, dx, dy)
        var time = 5000L
        for (i in 1..12) { time += 16; keys.move(0, dx + (px - dx) * i / 12, dy + (py - dy) * i / 12, time) }
        keys.up(0, px, py, time + 16)
        assertEquals(listOf(false, true, false), swipeApostrophes)
        assertEquals(PopKeys.Page.LETTERS, keys.page, "a swipe out to ?123 doesn't turn the page")
        tapKind(PopKeys.Kind.SPACE)
        out.clear()
        val (cx, cy) = center(keys.testKey(",")!!)
        keys.down(0, cx, cy); keys.up(0, cx, cy)
        assertEquals(listOf(","), out)
    }

    /** The period has no swipe target: a swipe ending there is just a swipe, and the period's face is ‽ (taps cycle . ! ?). */
    @Test fun thePeriodIsOnlyATapKeyShowingAnInterrobang() {
        swipeThrough("today.")
        assertEquals(1, swipes.size)
        assertEquals(emptyList(), out, "nothing typed key by key: no period of its own")
        val per = keys.testKey(".")!!
        keys.down(0, per.centerX(), per.centerY()); keys.up(0, per.centerX(), per.centerY())
        assertEquals(listOf("."), out, "a tap on it types a period (the service cycles repeat taps)")
    }

    @Test fun aSwipeOvershootingXIntoTheCommasTopEdgeIsNoApostrophe() {
        val comma = keys.testKey(",")!!
        val (sx, sy) = center(keys.testKey("s")!!)
        keys.down(0, sx, sy)
        var time = 1000L
        // s down past x, just into the comma's very top
        val endY = comma.top + comma.height() * 0.1f
        for (i in 1..12) { time += 16; keys.move(0, sx + (comma.centerX() - sx) * i / 12, sy + (endY - sy) * i / 12, time) }
        keys.up(0, comma.centerX(), endY, time + 16)
        assertEquals(listOf(false), swipeApostrophes)
    }

    @Test fun cyclingSuggestionsRemainsAvailableOnTheCommaHold() {
        keys.cycleReady = true
        slideCommaTo(2)
        slideCommaTo(2)
        slideCommaTo(3)
        assertEquals(listOf("cycle", "cycle", "menu"), out)
        tap(",")
        assertEquals(",", out.last(), "comma tap still types a comma")
    }

    @Test fun holdingSpaceOpensTheCursorPadAndTheSameFingerDrivesIt() {
        val (sx, sy) = center(keys.testKind(PopKeys.Kind.SPACE)!!)
        keys.down(0, sx, sy)
        elapse() // held still: the pad
        assertEquals(PopKeys.Page.CURSOR, keys.page)
        assertEquals(listOf("stick:start"), out, "no space typed; the pad started")
        // still down: the drag moves the cursor, 8 a column (here dp = px)
        keys.move(0, sx + 17f, sy)
        assertEquals("stick:2,0", out.last())
        keys.up(0, sx + 17f, sy)
        assertEquals(listOf("stick:start", "stick:2,0", "stick:tap", "stick:end"), out)
        assertEquals(PopKeys.Page.CURSOR, keys.page, "let go: the pad stays")
        // the bottom row is still there; ABC goes back to the letters
        assertNotNull(keys.testKind(PopKeys.Kind.SPACE))
        tap("ABC")
        assertEquals(PopKeys.Page.LETTERS, keys.page)
    }

    @Test fun theCursorPadsArrowsStepAndItsHoldSelectsAndItsChipsEdit() {
        val (sx, sy) = center(keys.testKind(PopKeys.Kind.SPACE)!!)
        keys.down(0, sx, sy); elapse(); keys.up(0, sx, sy)
        out.clear()
        val pad = keys.testCursorPad
        assertTrue(!pad.isEmpty && pad.bottom <= keys.testKind(PopKeys.Kind.SPACE)!!.top, "the pad over the bottom row")
        // a tap at its right edge: one step right
        keys.down(1, pad.right - 12f, pad.centerY()); keys.up(1, pad.right - 12f, pad.centerY())
        assertEquals(listOf("stick:start", "stick:1,0", "stick:end"), out)
        // held still, then dragged: a selection
        out.clear()
        keys.down(2, pad.centerX(), pad.centerY()); elapse()
        keys.move(2, pad.centerX() - 9f, pad.centerY())
        keys.up(2, pad.centerX() - 9f, pad.centerY())
        assertEquals(listOf("stick:start", "stick:select", "stick:-1,0,sel", "stick:end"), out)
        // the chips: cut needs a selection
        out.clear()
        fun chip(i: Int) { val r = keys.testPadChip(i); keys.down(3, r.centerX(), r.centerY()); keys.up(3, r.centerX(), r.centerY()) }
        chip(1)
        assertEquals(emptyList(), out, "nothing selected: no cut")
        selection = true
        chip(1); chip(0); chip(3)
        assertEquals(listOf("edit:CUT", "edit:SELECT_ALL", "edit:PASTE"), out)
    }

    @Test fun slidingOnSpaceStillMovesTheCursorAndNeverOpensThePad() {
        val (sx, sy) = center(keys.testKind(PopKeys.Kind.SPACE)!!)
        keys.down(0, sx, sy)
        keys.move(0, sx - 40f, sy, android.os.SystemClock.uptimeMillis() + 400)
        elapse()
        keys.up(0, sx - 40f, sy)
        assertEquals(PopKeys.Page.LETTERS, keys.page)
        assertTrue(out.isNotEmpty() && out.all { it == "LEFT+" }, "$out")
    }

    /** The comma held and slid left: the emoji panel. */
    private fun openEmoji() = slideCommaTo(0)

    /** The panel's search bar: the letters type into the search, the strip shows what it finds, a tap types one; ✕ or Enter goes back. */
    @Test fun theEmojiPanelSearchesByTypedWords() {
        openEmoji()
        val bar = keys.testEmojiSearch()
        assertFalse(bar.isEmpty, "a search bar atop the panel")
        keys.down(0, bar.centerX(), bar.centerY()); keys.up(0, bar.centerX(), bar.centerY())
        assertEquals(PopKeys.Page.LETTERS, keys.page)
        assertEquals("", keys.testEmojiQuery)
        out.clear()
        for (c in "lol") tap(c.toString())
        tap("z"); keys.down(0, keys.testKind(PopKeys.Kind.BACK)!!.centerX(), keys.testKind(PopKeys.Kind.BACK)!!.centerY())
        keys.up(0, keys.testKind(PopKeys.Kind.BACK)!!.centerX(), keys.testKind(PopKeys.Kind.BACK)!!.centerY())
        assertEquals("lol", keys.testEmojiQuery, "letters and ⌫ go to the search")
        assertEquals(emptyList(), out, "nothing into the field yet")
        val (_, found) = keys.testSearchStrip()
        assertEquals("😂", found.first().second, "${found.map { it.second }}")
        val cell = found.first().first
        keys.down(0, cell.centerX(), cell.centerY()); keys.up(0, cell.centerX(), cell.centerY())
        assertEquals(listOf("😂"), out, "a found emoji goes into the field")
        assertEquals("😂", memory.recent().first())
        assertEquals("lol", keys.testEmojiQuery, "and the search stays, for another")
        // "laugh" finds 🤣 before 😂 in the panel's order; the one used lately comes first
        repeat(3) { keys.testKind(PopKeys.Kind.BACK)!!.let { keys.down(0, it.centerX(), it.centerY()); keys.up(0, it.centerX(), it.centerY()) } }
        for (c in "laugh") tap(c.toString())
        val laughs = keys.testSearchStrip().second.map { it.second }
        assertTrue("🤣" in laughs && laughs.first() == "😂", "lately used first among what matches: $laughs")
        repeat(5) { keys.testKind(PopKeys.Kind.BACK)!!.let { keys.down(0, it.centerX(), it.centerY()); keys.up(0, it.centerX(), it.centerY()) } }
        for (c in "lol") tap(c.toString())

        tap(" "); for (c in "zqx") tap(c.toString())
        assertTrue(keys.testSearchStrip().second.isEmpty(), "nothing found")
        val (close, _) = keys.testSearchStrip()
        keys.down(0, close.centerX(), close.centerY()); keys.up(0, close.centerX(), close.centerY())
        assertEquals(PopKeys.Page.EMOJI, keys.page, "✕: back to the panel")
        assertNull(keys.testEmojiQuery)

        keys.down(0, bar.centerX(), bar.centerY()); keys.up(0, bar.centerX(), bar.centerY())
        tap("h")
        tapKind(PopKeys.Kind.ENTER)
        assertEquals(PopKeys.Page.EMOJI, keys.page, "Enter: back to the panel")
        assertEquals(listOf("😂"), out, "no Enter into the field")
    }

    @Test fun theEmojiPanelOpensFromTheCommaAndATapTypesAnEmoji() {
        openEmoji()
        assertEquals(PopKeys.Page.EMOJI, keys.page)
        assertEquals(emptyList(), out, "no comma typed")
        val r = assertNotNull(keys.testEmoji("😂"))
        keys.down(1, r.centerX(), r.centerY()); keys.up(1, r.centerX(), r.centerY())
        assertEquals(listOf("😂"), out)
        assertEquals(listOf("😂"), memory.recent(), "remembered as recent")
        // ⌫ is there, and ABC goes back to the letters
        tapKind(PopKeys.Kind.BACK)
        assertEquals("DELETE", out.last())
        tap("ABC")
        assertEquals(PopKeys.Page.LETTERS, keys.page)
        // opened again: recents first
        openEmoji()
        val recent = assertNotNull(keys.testEmoji("😂"))
        assertTrue(recent.top < keys.testEmoji("😀")!!.top, "recents above the smileys")
        // a tap on the comma still types one
        tap("ABC"); out.clear()
        tap(",")
        assertEquals(listOf(","), out)
    }

    @Test fun aDragScrollsTheGridWithoutTypingAndATabJumpsToItsGroup() {
        openEmoji()
        val g = keys.testEmojiGrid
        keys.down(1, g.centerX(), g.bottom - 10f)
        var t = 2000L
        for (i in 1..10) { t += 16; keys.move(1, g.centerX(), g.bottom - 10f - i * 15f, t) }
        keys.up(1, g.centerX(), g.bottom - 160f, t + 16)
        assertEquals(emptyList(), out, "a scroll types nothing")
        assertTrue(keys.testEmojiScroll > 100f, "scrolled ${keys.testEmojiScroll}")
        val food = assertNotNull(keys.testEmojiTab("food"))
        keys.down(2, food.centerX(), food.centerY()); keys.up(2, food.centerX(), food.centerY())
        val pear = assertNotNull(keys.testEmoji("🍏"))
        assertTrue(pear.top >= g.top && pear.top < g.top + 60f, "the food group at the top: ${pear.top} in $g")
    }

    @Test fun holdingAnEmojiThatTakesASkinToneOffersTheTonesAndRemembersThePick() {
        openEmoji()
        val people = assertNotNull(keys.testEmojiTab("people"))
        keys.down(1, people.centerX(), people.centerY()); keys.up(1, people.centerX(), people.centerY())
        val thumbs = assertNotNull(keys.testEmoji("👍"))
        keys.down(2, thumbs.centerX(), thumbs.centerY()); elapse()
        val choices = assertNotNull(keys.testChoices(2))
        assertEquals(6, choices.size)
        val medium = choices[3]
        keys.move(2, medium.centerX(), medium.centerY())
        keys.up(2, medium.centerX(), medium.centerY())
        assertEquals(listOf("👍🏽"), out)
        assertEquals(3, memory.tone("👍"))
        // the grid now shows it in that tone, and a tap types it so
        val toned = assertNotNull(keys.testEmoji("👍🏽"))
        keys.down(3, toned.centerX(), toned.centerY()); keys.up(3, toned.centerX(), toned.centerY())
        assertEquals(listOf("👍🏽", "👍🏽"), out)
    }

    @Test fun shiftAndBackspaceEdgesNextToLettersTypeTheLetters() {
        val shift = keys.testKind(PopKeys.Kind.SHIFT)!!
        val back = keys.testKind(PopKeys.Kind.BACK)!!
        val a = keys.testKey("a")!!; val l = keys.testKey("l")!!
        fun tapAt(x: Float, y: Float) { keys.down(0, x, y); keys.up(0, x, y) }
        // low on a (into ⇧'s top), low on l (into ⌫'s top): only the thin top band
        tapAt(a.centerX(), shift.top + shift.height() * 0.06f)
        tapAt(l.centerX(), back.top + back.height() * 0.06f)
        // wide of z (into ⇧'s inner side), wide of m (into ⌫'s inner side): only the thin inner band
        tapAt(shift.right - shift.width() * 0.05f, shift.centerY())
        tapAt(back.left + back.width() * 0.05f, back.centerY())
        assertEquals(listOf("a", "l", "z", "m"), out)
        // voicebar-ado: past those thin bands, ⇧ and ⌫ are themselves (they used to give up 30% and 25%)
        tapAt(back.left + back.width() * 0.2f, back.centerY())
        assertEquals("DELETE", out.last())
        tapAt(l.centerX(), back.top + back.height() * 0.2f)
        assertEquals("DELETE", out.last())
        out.clear()
        // their middles are still ⇧ and ⌫
        tapAt(shift.centerX() - shift.width() * 0.1f, shift.bottom - shift.height() * 0.3f)
        assertEquals(PopKeys.Shift.ONCE, keys.shift)
        tapAt(back.centerX() + back.width() * 0.1f, back.bottom - back.height() * 0.3f)
        assertEquals("DELETE", out.last())
    }

    @Test fun theSymbolPagesHaveTheLettersRoomOverSpace() {
        val letters = keys.testKey("m")!!.bottom
        val space = keys.testKind(PopKeys.Kind.SPACE)!!.top
        tap("?123")
        assertEquals(space, keys.testKind(PopKeys.Kind.SPACE)!!.top, "space where it was")
        assertEquals(letters, keys.testKey("?")!!.bottom, 0.5f, "the row over space as far from it as the letters")
    }

    @Test fun theGapsBetweenKeysStillType() {
        val a = keys.testKey("a")!!
        val s = keys.testKey("s")!!
        val x = (a.right + s.left) / 2 - 0.5f
        keys.down(0, x, a.centerY()); keys.up(0, x, a.centerY())
        assertEquals(listOf("a"), out)
    }

    @Test fun aTapThatRollsOverAnEdgeAsItLiftsTypesTheKeyItLandedOn() {
        val r = keys.testKey("r")!!
        val t = keys.testKey("t")!!
        // down just inside r's right edge, lifted just inside t: a finger rolling, not a slide
        keys.down(0, r.right - 3f, r.centerY()); keys.move(0, t.left + 3f, t.centerY()); keys.up(0, t.left + 3f, t.centerY())
        assertEquals(listOf("r"), out)
    }

    /** Odds of [likely] being next, the rest spread over the other letters. */
    private fun odds(likely: Char, p: Float = 0.9f) = FloatArray(26) { if (it == likely - 'a') p else (1f - p) / 25f }

    @Test fun nearAnEdgeTheLikelierLetterWinsButAKeysMiddleIsAlwaysItself() {
        val r = keys.testKey("r")!!
        val nearE = r.left + r.width() * 0.1f
        keys.down(0, nearE, r.centerY()); keys.up(0, nearE, r.centerY())
        assertEquals(listOf("r"), out, "by place alone, it's r")
        keys.letterOdds = odds('e')
        keys.down(0, nearE, r.centerY()); keys.up(0, nearE, r.centerY())
        assertEquals("e", out.last(), "e is far likelier next: r's edge goes to e")
        keys.down(0, r.centerX(), r.centerY()); keys.up(0, r.centerX(), r.centerY())
        assertEquals("r", out.last(), "r's middle is r, however unlikely")
        // ... and a likely r takes e's edge
        val e = keys.testKey("e")!!
        keys.letterOdds = odds('r')
        keys.down(0, e.right - 2f, e.centerY()); keys.up(0, e.right - 2f, e.centerY())
        assertEquals("r", out.last())
        // a little drift as it lifts doesn't undo it
        keys.down(0, e.right - 2f, e.centerY()); keys.move(0, e.right - 6f, e.centerY() + 2f); keys.up(0, e.right - 6f, e.centerY() + 2f)
        assertEquals("r", out.last())
    }

    @Test fun evenOddsOrNoOddsGoByPlace() {
        val r = keys.testKey("r")!!
        keys.letterOdds = FloatArray(26) { 1f / 26 }
        keys.down(0, r.left + 2f, r.centerY()); keys.up(0, r.left + 2f, r.centerY())
        keys.down(0, r.right - 2f, r.centerY()); keys.up(0, r.right - 2f, r.centerY())
        assertEquals(listOf("r", "r"), out)
    }

    @Test fun aTappedLetterTellsWhereTheFingerCameDownForAutocorrect() {
        val h = keys.testKey("h")!!
        keys.down(0, h.centerX() + 6f, h.centerY() - 4f); keys.up(0, h.centerX() + 6f, h.centerY() - 4f)
        assertEquals(listOf("h"), out)
        val t = letterTaps.single()
        assertEquals(h.centerX() + 6f, t.x, .001f); assertEquals(h.centerY() - 4f, t.y, .001f)
        val g = assertNotNull(lastGrid)
        assertEquals(h.centerX(), g.centers[2 * ('h' - 'a')]); assertEquals(keys.testKey("q")!!.width(), g.keyW)
        // A roll keeps the measured point at reassignment as well as the original contact.
        val a = keys.testKey("a")!!; val s = keys.testKey("s")!!
        keys.down(0, a.centerX(), a.centerY()); keys.move(0, s.centerX() - 6f, s.centerY() + 3f); keys.up(0, s.centerX(), s.centerY())
        val rolled = evidence.last()
        assertEquals('a', rolled.base)
        assertEquals('s', rolled.emitted)
        assertEquals(TapEvidence.Kind.ROLL, rolled.kind)
        assertEquals(a.centerX(), rolled.layout.toPixels(rolled.down).x, .001f)
        assertEquals(s.centerX() - 6f, letterTaps.last().x, .001f)
        assertEquals(s.centerY() + 3f, letterTaps.last().y, .001f)
        // not for a swipe, an accent picked from a hold, or the other pages
        letterTaps.clear()
        swipeThrough("then")
        val e = keys.testKey("e")!!
        keys.down(0, e.centerX(), e.centerY()); elapse(); keys.up(0, e.centerX(), e.centerY())
        tapKind(PopKeys.Kind.PAGE); tap("1")
        assertTrue(letterTaps.isEmpty())
    }

    @Test fun centersAndBordersRetainTheirOwnMeasuredLayoutAcrossWidthsAndHands() {
        for (width in listOf(300f, 440f, 800f)) for (hand in listOf(null, PopKeys.Hand.LEFT, PopKeys.Hand.RIGHT)) {
            keys.hand = hand
            keys.layout(RectF(0f, -230f, width, 50f))
            val r = assertNotNull(keys.testKey("r"))
            keys.letterOdds = odds('e')
            for (fraction in listOf(0f, .25f, .34f, .38f, .46f)) {
                val x = r.centerX() - r.width() * fraction
                tapAt(x, r.centerY())
                val contact = evidence.last()
                assertEquals('r', contact.base)
                assertEquals(fraction < PopKeys.TAP_CORE, contact.center)
                assertEquals(if (fraction < PopKeys.TAP_CORE) 'r' else 'e', contact.emitted)
                assertEquals(x, contact.measured.x, .001f)
            }
            val space = assertNotNull(keys.testKind(PopKeys.Kind.SPACE))
            keys.spaceOdds = .99f
            tapAt(space.centerX(), space.centerY())
            val center = evidence.last()
            assertEquals(' ', center.base)
            assertEquals(' ', center.emitted)
            assertTrue(center.center)
            tapAt(space.centerX(), space.top + 1f)
            val edge = evidence.last()
            assertEquals(' ', edge.emitted)
            assertFalse(edge.center)
            assertTrue(center.layout === edge.layout)
        }
    }

    @Test fun incompatibleOrInvalidGeometryCannotInventEvidence() {
        val r = assertNotNull(keys.testKey("r"))
        val (x, y) = center(r)
        keys.down(0, x, y)
        keys.layout(RectF(0f, -240f, 310f, 50f))
        keys.up(0, x, y)
        assertEquals(listOf("r"), out)
        assertTrue(evidence.isEmpty())

        val invalid = KeyGrid(FloatArray(52), Float.NaN, 1f)
        assertEquals(null, invalid.normalized(1f, 1f))
        assertEquals(0f, invalid.fit(Tap(1f, 1f), 'r'))
        assertFalse(invalid.neighbors('r', 'e'))
        val valid = KeyGrid(FloatArray(52), 1f, 1f)
        assertEquals(0f, valid.fit(Tap(Float.NaN, 1f), 'r'))
    }

    @Test fun touchesOutToTheScreensEdgesGoToTheKeyAtThatEndOfTheRow() {
        // the card sits 6 dp in from the screen's sides; past it, and in the a/l row's half-key spacers, still keys
        val a = keys.testKey("a")!!; val l = keys.testKey("l")!!
        val q = keys.testKey("q")!!; val p = keys.testKey("p")!!
        for ((x, y, want) in listOf(Triple(-6f, a.centerY(), "a"), Triple(a.left - 10f, a.centerY(), "a"), Triple(446f, l.centerY(), "l"),
            Triple(l.right + 10f, l.centerY(), "l"), Triple(-6f, q.centerY(), "q"), Triple(446f, p.top + 2f, "p"))) {
            assertTrue(keys.contains(x, y), "($x, $y) is the keyboard's")
            out.clear(); keys.down(0, x, y); keys.up(0, x, y)
            assertEquals(listOf(want), out, "a touch at ($x, $y)")
        }
        // a swipe that starts at the very edge is a swipe
        val s = keys.testKey("s")!!; val d = keys.testKey("d")!!
        keys.down(0, -6f, a.centerY()); keys.move(0, s.centerX(), s.centerY(), 50L); keys.move(0, d.centerX(), d.centerY(), 100L); keys.up(0, d.centerX(), d.centerY(), 150L)
        assertEquals(1, swipes.size)
        // above the panel isn't the keyboard's
        assertFalse(keys.contains(-6f, -231f))
    }

    // ---------------------------------------------------------------- one-handed

    private fun tapAt(x: Float, y: Float) { keys.down(0, x, y); keys.up(0, x, y) }
    private fun tapHand(kind: PopKeys.Kind) { val (x, y) = center(assertNotNull(keys.testHandKey(kind), "$kind is up")); tapAt(x, y) }

    @Test fun oneHandedTheKeysDrawInToTheChosenEdge() {
        // a 440 panel: 428 inside its margins, 80% of which is past the 340 most
        keys.hand = PopKeys.Hand.RIGHT
        val q = keys.testKey("q")!!; val p = keys.testKey("p")!!
        assertEquals(434f, p.right, 0.01f)
        assertEquals(94f, q.left, 0.01f)
        assertEquals(94f, keys.testKind(PopKeys.Kind.PAGE)!!.left, 0.01f)
        assertEquals(434f, keys.testKind(PopKeys.Kind.ENTER)!!.right, 0.01f)
        // its two keys in the room to the left, the full-width one above the other
        val full = assertNotNull(keys.testHandKey(PopKeys.Kind.HAND_FULL))
        val move = assertNotNull(keys.testHandKey(PopKeys.Kind.HAND_MOVE))
        assertTrue(full.right < q.left && move.right < q.left && full.left >= 6f)
        assertTrue(full.bottom <= move.top)
        // the letters type as ever, and swipes and autocorrect see where they now are
        tap("h")
        assertEquals(listOf("h"), out)
        assertEquals(keys.testKey("h")!!.centerX(), lastGrid!!.centers[2 * ('h' - 'a')], 0.01f)
        // anywhere else in the room is nothing; past the screen-side end of a row is still its end key
        tapAt(20f, q.centerY())
        tapAt(60f, keys.testKind(PopKeys.Kind.SPACE)!!.centerY())
        assertEquals(listOf("h"), out)
        tapAt(439f, q.centerY())
        assertEquals(listOf("h", "p"), out)
    }

    @Test fun oneHandedItsKeysMoveItAndPutItBack() {
        keys.hand = PopKeys.Hand.RIGHT
        tapHand(PopKeys.Kind.HAND_MOVE)
        assertEquals(PopKeys.Hand.LEFT, keys.hand)
        assertEquals("hand:LEFT", out.last())
        assertEquals(6f, keys.testKey("q")!!.left, 0.01f)
        assertTrue(keys.testHandKey(PopKeys.Kind.HAND_MOVE)!!.left > keys.testKey("p")!!.right)
        tapHand(PopKeys.Kind.HAND_FULL)
        assertEquals(null, keys.hand)
        assertEquals("hand:null", out.last())
        assertEquals(null, keys.testHandKey(PopKeys.Kind.HAND_FULL), "full width: no room, no keys")
        assertEquals(6f, keys.testKey("q")!!.left, 0.01f)
        assertEquals(434f, keys.testKey("p")!!.right, 0.01f)
    }

    @Test fun oneHandedTheSuggestionsStayOverTheKeys() {
        keys.suggestions = listOf("you", "your", "you're")
        keys.hand = PopKeys.Hand.RIGHT
        assertEquals(94f, keys.testSlot(0).left, 0.01f)
        assertEquals(keys.testVoiceButton.left, keys.testSlot(2).right, 0.01f)
        // The one-handed room is inactive; the outer edge now belongs to the microphone.
        val y = keys.testSlot(0).centerY()
        tapAt(20f, y)
        assertTrue(out.none { it.startsWith("suggest") })
        tapAt(keys.testSlot(2).centerX(), y)
        assertEquals("suggest:you're", out.last())
        tapAt(439f, y)
        assertEquals("voice", out.last())
    }

    @Test fun oneHandedWidthOnACoverAndAnUnfoldedScreen() {
        // the Fold's cover (411 dp, 387 inside the panel's margins) and its inner screen (750)
        assertEquals(309.6f, PopKeys.oneHandWidth(387f, 1f), 0.01f)
        assertEquals(340f, PopKeys.oneHandWidth(726f, 1f), 0.01f)
        // a small panel still leaves room for its keys
        assertEquals(240f, PopKeys.oneHandWidth(300f, 1f), 0.01f)
        assertEquals(190f, PopKeys.oneHandWidth(250f, 1f), 0.01f)
    }

    @Test fun tappingNumbersKeepsTheNumbersPage() {
        tap("?123")
        assertEquals(PopKeys.Page.NUMBERS, keys.page)
        tap("1")
        assertEquals(listOf("1"), out)
        assertEquals(PopKeys.Page.NUMBERS, keys.page)
    }

    /** voicebar-o0ik: as Gboard and iOS, symbols keep the page up; space and an apostrophe go back to the letters. */
    @Test fun symbolsKeepTheirPageSpaceAndApostropheGoBack() {
        tap("?123")
        tap("("); tap("!"); tap("4")
        assertEquals(PopKeys.Page.NUMBERS, keys.page, "symbols and digits stay")
        tapKind(PopKeys.Kind.SPACE)
        assertEquals(PopKeys.Page.LETTERS, keys.page, "space goes back")
        tap("?123"); tap("=\\<"); tap("€")
        assertEquals(PopKeys.Page.SYMBOLS, keys.page)
        tapKind(PopKeys.Kind.SPACE)
        assertEquals(PopKeys.Page.LETTERS, keys.page)
        tap("?123"); tap("'")
        assertEquals(PopKeys.Page.LETTERS, keys.page, "an apostrophe goes back, for don't and Sam's")
        assertEquals(listOf("(", "!", "4", " ", "€", " ", "'"), out)
    }

    private fun slideFromPageKey(pageKey: String, destination: PopKeys.Page, label: String) {
        val (x0, y0) = center(assertNotNull(keys.testKey(pageKey)))
        keys.down(0, x0, y0)
        assertEquals(destination, keys.page)
        val (x1, y1) = center(assertNotNull(keys.testKey(label)))
        keys.move(0, (x0 + x1) / 2, (y0 + y1) / 2)
        keys.move(0, x1, y1)
        keys.up(0, x1, y1)
    }

    @Test fun slidingFromAPageKeyToASymbolTypesItAndGoesBackToTheLetters() {
        slideFromPageKey("?123", PopKeys.Page.NUMBERS, "!")
        assertEquals(PopKeys.Page.LETTERS, keys.page)
        tap("?123")
        slideFromPageKey("=\\<", PopKeys.Page.SYMBOLS, "€")
        assertEquals(PopKeys.Page.LETTERS, keys.page)
        assertEquals(listOf("!", "€"), out)
    }

    @Test fun slidingToADigitStillTypesItAndReturnsToTheSourcePage() {
        slideFromPageKey("?123", PopKeys.Page.NUMBERS, "5")
        assertEquals(listOf("5"), out)
        assertEquals(PopKeys.Page.LETTERS, keys.page)
    }

    @Test fun aNewTextFieldResetsEitherSymbolPageToLetters() {
        for (page in listOf(PopKeys.Page.NUMBERS, PopKeys.Page.SYMBOLS)) {
            tap("?123")
            if (page == PopKeys.Page.SYMBOLS) tap("=\\<")
            assertEquals(page, keys.page)
            keys.reset()
            assertEquals(PopKeys.Page.LETTERS, keys.page)
        }
    }

    @Test fun slidingBackOntoThePageKeyKeepsTheNewPage() {
        val (x0, y0) = center(keys.testKey("?123")!!)
        keys.down(0, x0, y0)
        val (x1, y1) = center(keys.testKey("5")!!)
        keys.move(0, x1, y1)
        keys.move(0, x0, y0)
        keys.up(0, x0, y0)
        assertTrue(out.isEmpty())
        assertEquals(PopKeys.Page.NUMBERS, keys.page)
    }

    @Test fun aFieldForNumbersOpensOnANumberPadThatStaysPut() {
        keys.pad = PopKeys.Pad.NUMBER
        keys.reset()
        assertEquals(PopKeys.Page.PAD, keys.page)
        tap("1"); tap("-"); tap("."); tap("0")
        tapKind(PopKeys.Kind.SPACE)
        assertEquals(listOf("1", "-", ".", "0", " "), out)
        assertEquals(PopKeys.Page.PAD, keys.page, "a sign or a point doesn't leave the pad")
        // the digits sit in three lined-up columns
        assertEquals(keys.testKey("1")!!.left, keys.testKey("7")!!.left, 0.01f)
        assertEquals(keys.testKey("8")!!.left, keys.testKey("0")!!.left, 0.01f)
        // ABC for letters, and ?123 there comes back to the pad
        tap("ABC")
        assertEquals(PopKeys.Page.LETTERS, keys.page)
        tap("?123")
        assertEquals(PopKeys.Page.PAD, keys.page)
    }

    @Test fun slidesAcrossTheNumberPadPageKeysKeepTheirExistingBehavior() {
        keys.pad = PopKeys.Pad.NUMBER
        keys.reset()
        slideFromPageKey("ABC", PopKeys.Page.LETTERS, "a")
        assertEquals(PopKeys.Page.PAD, keys.page)
        tap("ABC")
        slideFromPageKey("?123", PopKeys.Page.PAD, "-")
        assertEquals(PopKeys.Page.LETTERS, keys.page)
        slideFromPageKey("?123", PopKeys.Page.PAD, "3")
        assertEquals(PopKeys.Page.LETTERS, keys.page)
        assertEquals(listOf("a", "-", "3"), out)
    }

    @Test fun aPhoneFieldsPadHasItsDialingMarksAndATextFieldOpensOnLetters() {
        keys.pad = PopKeys.Pad.PHONE
        keys.reset()
        tap("+"); tap("5"); tap("#"); tap("*")
        assertEquals(listOf("+", "5", "#", "*"), out)
        keys.pad = null
        keys.reset()
        assertEquals(PopKeys.Page.LETTERS, keys.page)
        assertEquals(PopKeys.Pad.NUMBER, PopKeys.padFor(android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL))
        assertEquals(PopKeys.Pad.PHONE, PopKeys.padFor(android.text.InputType.TYPE_CLASS_PHONE))
        assertEquals(PopKeys.Pad.DATETIME, PopKeys.padFor(android.text.InputType.TYPE_CLASS_DATETIME))
        assertEquals(null, PopKeys.padFor(android.text.InputType.TYPE_CLASS_TEXT))
    }

    @Test fun holdingEnterJustPressesIt() {
        // nothing rewrites the message: a long press on ↵ is ↵
        val (x, y) = center(keys.testKind(PopKeys.Kind.ENTER)!!)
        keys.down(0, x, y); elapse(); keys.up(0, x, y)
        assertEquals(listOf("ENTER"), out)
    }

    @Test fun theOfferTakesTheStripAndAnswersEitherWay() {
        keys.suggestions = listOf("a", "b", "c")
        keys.offer = "Always “words” for “wires”?"
        val s = keys.testSlot(1)
        keys.down(0, s.centerX(), s.centerY()); keys.up(0, s.centerX(), s.centerY())
        val first = keys.testSlot(0)
        keys.down(0, first.left + 5f, first.centerY()); keys.up(0, first.left + 5f, first.centerY())
        assertEquals(listOf("offer:true", "offer:false"), out)
        keys.offer = null
        keys.down(0, s.centerX(), s.centerY()); keys.up(0, s.centerX(), s.centerY())
        assertEquals("suggest:a", out.last())
    }

    @Test fun theRenderedStripUsesTheSameSlotsAndChoicesAsTouchDown() {
        fun choice(text: String, role: StripChoice.Role) = StripChoice(text, "ma kde", 4, 10, 1, 2, 3, role)
        val source = Palette(ApplicationProvider.getApplicationContext())
        fun drawWords(): Map<String, Float> {
            val words = mutableMapOf<String, Float>()
            val canvas = object : Canvas() {
                override fun drawText(text: String, x: Float, y: Float, paint: Paint) { words[text] = x }
            }
            keys.draw(canvas, source, 1f)
            return words
        }

        val automatic = choice("made", StripChoice.Role.AUTOMATIC)
        val literal = choice("ma kde", StripChoice.Role.LITERAL)
        val manual = choice("make", StripChoice.Role.MANUAL)
        val manual2 = choice("mate", StripChoice.Role.MANUAL)
        keys.showStripChoices(listOf(automatic, literal, manual))
        val slots = (0..2).map { keys.testSlot(it).centerX() }
        var shown = drawWords()
        assertEquals(listOf(slots[1], slots[0], slots[2]), listOf("made", "ma kde", "make").map { shown[it] })
        keys.showStripChoices(listOf(literal, manual, manual2))
        shown = drawWords()
        assertEquals(listOf(slots[1], slots[0], slots[2]), listOf("ma kde", "make", "mate").map { shown[it] })

        val left = keys.testSlot(0)
        keys.down(7, left.centerX(), left.centerY())
        keys.showStripChoices(listOf(literal, manual2))
        keys.up(7, left.centerX(), left.centerY())
        assertEquals(listOf(manual), acceptedChoices)
        keys.offer = "Keep this word?"
        assertFalse("ma kde" in drawWords())
        val middle = keys.testSlot(1)
        tapAt(middle.centerX(), middle.centerY())
        assertEquals(listOf("offer:true"), out)
        keys.offer = null
        keys.showStripChoices(emptyList())
        keys.down(8, left.centerX(), left.centerY())
        assertFalse("mate" in drawWords())
        keys.showStripChoices(listOf(literal, manual2))
        keys.up(8, left.centerX(), left.centerY())
        assertEquals(listOf(manual), acceptedChoices, "an empty slot stays empty for the duration of the tap")
    }

    // ---------------------------------------------------------------- the gap over Space, the strip's cells

    @Test fun theLettersPageKeepsItsVerticalSpacingAndWidensPunctuationAndSpace() {
        val z = keys.testKey("z")!!; val a = keys.testKey("a")!!; val q = keys.testKey("q")!!
        val space = RectF(keys.testKind(PopKeys.Kind.SPACE)!!)
        val page = RectF(keys.testKey("?123")!!)
        val period = RectF(keys.testKey(".")!!)
        // the comma (the apostrophe while swiping) as wide as the period, from Space
        assertEquals(period.width(), keys.testKey(",")!!.width(), .001f)
        val enter = RectF(keys.testKind(PopKeys.Kind.ENTER)!!)
        assertEquals(PopKeys.ROW_GAP_DP + PopKeys.LETTER_ROW_EXTRA_GAP_DP, space.top - z.bottom, .001f)
        assertEquals(PopKeys.ROW_GAP_DP, z.top - a.bottom, .001f)
        assertEquals(PopKeys.ROW_GAP_DP, a.top - q.bottom, .001f)
        assertEquals(q.height(), z.height(), .001f)
        // The numbers page keeps the original bottom-row widths and the same vertical spacing.
        tapKind(PopKeys.Kind.PAGE)
        assertEquals(PopKeys.Page.NUMBERS, keys.page)
        val one = keys.testKey("1")!!; val at = keys.testKey("@")!!; val star = keys.testKey("*")!!
        assertEquals(PopKeys.ROW_GAP_DP, at.top - one.bottom, .001f)
        assertEquals(PopKeys.ROW_GAP_DP + PopKeys.LETTER_ROW_EXTRA_GAP_DP, keys.testKind(PopKeys.Kind.SPACE)!!.top - star.bottom, .001f)
        val originalSpace = keys.testKind(PopKeys.Kind.SPACE)!!
        assertEquals(space.top, originalSpace.top, .001f)
        assertTrue(space.width() > originalSpace.width())
        assertEquals(keys.testKey(".")!!.width() * 1.25f, period.width(), .001f)
        assertEquals(enter.left, keys.testKind(PopKeys.Kind.ENTER)!!.left, .001f)
        assertEquals(page, keys.testKey("ABC"))
    }

    @Test fun inTheGapTheLetterAboveTypesAndSpacesWholeVisibleKeyIsSpace() {
        val space = keys.testKind(PopKeys.Kind.SPACE)!!
        val over = "zxcvbnm".map { it.toString() }.filter { keys.testKey(it)!!.centerX().let { x -> x > space.left && x < space.right } }
        assertTrue("n" in over && "b" in over, "n and b sit over Space: $over")
        for (label in over) {
            val r = keys.testKey(label)!!
            fun at(y: Float): String { out.clear(); tapAt(r.centerX(), y); return out.single() }
            assertEquals(label, at(r.centerY()))
            assertEquals(label, at(r.bottom + 1f), "$label: just under its key")
            assertEquals(label, at((r.bottom + space.top) / 2), "$label: the middle of the gap")
            assertEquals(label, at(space.top - 0.5f), "$label: the gap's last pixel")
            assertEquals(" ", at(space.top + 0.5f), "$label: Space's drawn top edge")
            assertEquals(" ", at(space.top + 3f), "$label: Space's upper edge")
        }
        // a swipe across the bottom letters still starts and reads as a swipe
        swipeThrough("vbnm")
        assertEquals(1, swipes.size)
    }

    @Test fun eachSuggestionCellIsWhollyItsWordsTargetEdgeToEdge() {
        keys.suggestions = listOf("the", "they", "them")
        val words = listOf("they", "the", "them")
        for (i in 0..2) {
            val r = keys.testSlot(i)
            for ((x, y) in listOf(r.left to r.top, r.left + 0.01f to r.bottom - 0.5f, r.right - 0.01f to r.centerY(), r.centerX() to r.top + 1f)) {
                out.clear(); tapAt(x, y)
                assertEquals(listOf("suggest:${words[i]}"), out, "cell $i at ($x, $y)")
            }
            if (i > 0) assertEquals(keys.testSlot(i - 1).right, r.left, "no seam between cells")
        }
        // the strip's two ends reach the screen's edge and the microphone, not past it
        out.clear(); tapAt(-6f, keys.testSlot(0).centerY())
        assertEquals(listOf("suggest:they"), out)
        out.clear(); val mic = keys.testVoiceButton; tapAt(mic.left, mic.centerY())
        assertEquals(listOf("voice"), out)
    }

    @Test fun anAcceptedSuggestionTapsOnceAndEmptyOrCanceledOnesDoNot() {
        keys.suggestions = listOf("the", "they")
        val mid = keys.testSlot(1); val right = keys.testSlot(2)
        haptics.clear()
        tapAt(mid.centerX(), mid.centerY())
        assertEquals(listOf("suggest:the"), out)
        assertEquals(listOf(HapticFeedbackConstants.KEYBOARD_TAP), haptics)
        // an empty cell: nothing goes in, nothing is felt
        out.clear(); haptics.clear()
        tapAt(right.centerX(), right.centerY())
        assertTrue(out.isEmpty()); assertTrue(haptics.isEmpty())
        // slid off its cell, or canceled: nothing
        keys.down(0, mid.centerX(), mid.centerY()); keys.move(0, right.centerX(), mid.centerY()); keys.up(0, right.centerX(), mid.centerY())
        keys.down(0, mid.centerX(), mid.centerY()); keys.cancel(); keys.up(0, mid.centerX(), mid.centerY())
        assertTrue(out.isEmpty()); assertTrue(haptics.isEmpty())
        // structured choices: one tap of feel per accepted choice, the choice unchanged
        val choice = StripChoice("made", "ma kde", 4, 10, 1, 2, 3, StripChoice.Role.AUTOMATIC)
        keys.showStripChoices(listOf(choice))
        tapAt(mid.centerX(), mid.centerY())
        assertEquals(listOf(choice), acceptedChoices)
        assertEquals(listOf(HapticFeedbackConstants.KEYBOARD_TAP), haptics)
    }

    @Test fun theStripHasThinRulesNoRestingPillAndAHeldCellLightsOnlyWhileHeld() {
        val source = Palette(ApplicationProvider.getApplicationContext())
        val rounds = mutableListOf<RectF>(); val rects = mutableListOf<RectF>()
        val canvas = object : Canvas() {
            override fun drawRoundRect(l: Float, t: Float, r: Float, b: Float, rx: Float, ry: Float, paint: Paint) { rounds += RectF(l, t, r, b) }
            override fun drawRect(l: Float, t: Float, r: Float, b: Float, paint: Paint) { rects += RectF(l, t, r, b) }
        }
        val strip = RectF(keys.testSlot(0).left, keys.testSlot(0).top, keys.testSlot(2).right, keys.testSlot(2).bottom)
        fun inStrip(r: RectF) = r.top >= strip.top && r.bottom <= strip.bottom && r.left >= strip.left && r.right <= strip.right
        fun draw() { rounds.clear(); rects.clear(); keys.draw(canvas, source, 1f) }
        keys.suggestions = listOf("the", "they", "them")
        for (pending in listOf(false, true)) {
            keys.correctionPending = pending
            draw()
            assertTrue(rounds.none(::inStrip), "no pill at rest (correction pending: $pending)")
            val rules = rects.filter(::inStrip)
            assertEquals(listOf(keys.testSlot(1).left, keys.testSlot(2).left), rules.map { it.centerX() })
            assertTrue(rules.all { it.width() == 1f && it.height() < strip.height() }, "1 dp rules, not borders")
        }
        val mid = keys.testSlot(1)
        keys.down(0, mid.centerX(), mid.centerY())
        draw()
        val lit = rounds.filter(::inStrip)
        assertEquals(1, lit.size)
        assertTrue(lit.single().left > keys.testSlot(1).left && lit.single().right < keys.testSlot(1).right)
        keys.move(0, keys.testSlot(2).centerX(), mid.centerY())
        draw()
        assertTrue(rounds.none(::inStrip), "slid off, the light goes")
        keys.up(0, keys.testSlot(2).centerX(), mid.centerY())
        // no words: no rules either
        keys.suggestions = emptyList()
        draw()
        assertTrue(rects.none(::inStrip))
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun theGapOverSpaceRendersEmpty() {
        val source = Palette(ApplicationProvider.getApplicationContext())
        val top = 240f
        val bitmap = Bitmap.createBitmap(440, 300, Bitmap.Config.ARGB_8888)
        keys.draw(Canvas(bitmap).apply { translate(0f, top) }, source, 1f)
        val n = keys.testKey("n")!!; val space = keys.testKind(PopKeys.Kind.SPACE)!!
        val x = n.centerX().toInt()
        fun alphaAt(y: Float) = android.graphics.Color.alpha(bitmap.getPixel(x, (y + top).toInt()))
        assertTrue(alphaAt(n.centerY()) > 0, "n is drawn")
        assertTrue(alphaAt(space.centerY()) > 0, "space is drawn")
        for (y in (n.bottom + 1f).toInt() until (space.top - 1f).toInt()) assertEquals(0, alphaAt(y.toFloat()), "gap pixel at $y")
    }
}
