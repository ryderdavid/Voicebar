package com.ryderdavid.voicebar

import android.graphics.RectF
import com.ryderdavid.voicebar.voice.TapEvidence
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** voicebar-abm: Gboard's number row over the letters, off by default. */
@RunWith(RobolectricTestRunner::class)
class NumberRowTest {
    private val out = mutableListOf<String>()
    private val pending = mutableListOf<Runnable>()
    private val swipes = mutableListOf<FloatArray>()
    private var height = PopKeys.DEFAULT_HEIGHT_DP
    private lateinit var keys: PopKeys

    /** The panel without the number row, as the docked keyboard lays it out at the default height (dp = px here). */
    private val cardH = PopKeys.DEFAULT_HEIGHT_DP + 52f - 6f // DockView's BAR_DP and KEYS_PANEL_INSET_DP
    private val width = 440f
    private fun card(h: Float) = RectF(0f, 50f - h, width, 50f)

    @Before fun setUp() {
        keys = PopKeys(object : PopKeys.Host {
            override fun dp(v: Float) = v
            override fun post(r: Runnable, delayMs: Long) { pending += r }
            override fun cancel(r: Runnable) { pending.remove(r) }
            override fun invalidate() {}
            override fun haptic(type: Int) {}
            override fun type(text: String) { out += text }
            override fun typeTap(text: String, evidence: TapEvidence) { out += text }
            override fun key(key: Bar.Key, repeat: Boolean) { out += key.name }
            override fun suggest(word: String) {}
            override fun close() {}
            override fun menu(anchor: RectF) {}
            override fun gboard() {}
            override fun swipe(points: List<com.ryderdavid.voicebar.swipe.SwipeDecoder.Point>, keys: FloatArray, caps: Int, apostrophe: Boolean) { swipes += keys }
            override fun keysHeight() = height
            override fun resizeTo(dp: Float, done: Boolean) { height = dp }
        })
        keys.layout(card(cardH))
    }

    private fun turnOn() {
        keys.numberRow = true
        keys.layout(card(cardH + PopKeys.numberRowExtraDp(cardH)))
    }

    private fun elapse() { val now = pending.toList(); pending.clear(); now.forEach { it.run() } }
    private fun rect(label: String) = assertNotNull(keys.testKey(label), "$label is on the keyboard")
    private fun tap(label: String) { val r = rect(label); keys.down(0, r.centerX(), r.centerY()); keys.up(0, r.centerX(), r.centerY()) }
    private fun tapKind(kind: PopKeys.Kind) { val r = keys.testKind(kind)!!; keys.down(0, r.centerX(), r.centerY()); keys.up(0, r.centerX(), r.centerY()) }
    private fun near(a: Float, b: Float, what: String) = assertTrue(kotlin.math.abs(a - b) < 0.01f, "$what: $a vs $b")

    @Test fun offByDefaultTheLettersHaveNoNumberRowAndQHoldsItsDigit() {
        assertEquals(false, Prefs.DEFAULT_NUMBER_ROW)
        assertEquals(listOf("qwertyuiop", "asdfghjkl", "zxcvbnm", ",."), keys.testRowLabels())
        assertNull(keys.testKey("1"))
        val r = rect("q")
        keys.down(0, r.centerX(), r.centerY()); elapse()
        keys.up(0, r.centerX(), r.centerY())
        assertEquals(listOf("1"), out)
    }

    @Test fun onTheLettersGetTheNumberRowOnTopAndItsKeysType() {
        turnOn()
        assertEquals(listOf("1234567890", "qwertyuiop", "asdfghjkl", "zxcvbnm", ",."), keys.testRowLabels())
        for (d in "1234567890") tap(d.toString())
        assertEquals("1234567890".map { it.toString() }, out)
        // the digits sit over the letters, a row gap apart
        assertTrue(rect("1").bottom + PopKeys.ROW_GAP_DP - rect("q").top < 0.01f)
        // the strip is still over the number row
        assertTrue(rect("5").top > keys.testSlot(1).bottom)
    }

    @Test fun offThe123AndSymbolPagesKeepTheirFourRows() {
        tapKind(PopKeys.Kind.PAGE) // ?123
        assertEquals(listOf("1234567890", "@#\$_&-+()/", "*\"':;!?", ",."), keys.testRowLabels())
        tapKind(PopKeys.Kind.PAGE) // =\<
        assertEquals(4, keys.testRowLabels().size)
        assertEquals("~`|•√π÷×¶∆", keys.testRowLabels().first())
    }

    @Test fun onThe123AndSymbolPagesGetTheRowTooAnd123AddsARowOfSymbols() {
        turnOn()
        tapKind(PopKeys.Kind.PAGE) // ?123
        assertEquals(PopKeys.Page.NUMBERS, keys.page)
        assertEquals(listOf("1234567890", "%=<>[]{}|\\", "@#\$_&-+()/", "*\"':;!?", ",."), keys.testRowLabels())
        tap("["); tap("7")
        assertEquals(listOf("[", "7"), out)
        tapKind(PopKeys.Kind.PAGE) // =\<
        assertEquals(PopKeys.Page.SYMBOLS, keys.page)
        assertEquals(listOf("1234567890", "~`|•√π÷×¶∆", "£¢€¥^°={}\\", "%©®™✓[]", "<>"), keys.testRowLabels())
    }

    @Test fun withTheRowOnTheKeysKeepTheirSizeAndPlaceFromPageToPage() {
        turnOn()
        val one = RectF(rect("1")); val e = RectF(rect("e")); val a = RectF(rect("a")); val z = RectF(rect("z"))
        tapKind(PopKeys.Kind.PAGE) // ?123
        near(rect("1").top, one.top, "the number row's top on ?123"); near(rect("1").height(), one.height(), "a digit's height on ?123")
        near(rect("%").top, e.top, "the new row sits where q–p are"); near(rect("%").height(), e.height(), "its height")
        near(rect("@").top, a.top, "@ sits where a–l are"); near(rect("*").top, z.top, "* sits where z–m are")
        tapKind(PopKeys.Kind.PAGE) // =\<
        near(rect("1").top, one.top, "the number row's top on =\\<")
        near(rect("~").top, e.top, "~ sits where q–p are"); near(rect("~").height(), e.height(), "its height")
        near(rect("£").top, a.top, "£ sits where a–l are"); near(rect("©").top, z.top, "© sits where z–m are")
    }

    @Test fun thePanelGrowsByExactlyOneLetterRowSoTheLettersAndBottomRowKeepTheirSize() {
        val e0 = RectF(rect("e")); val z0 = RectF(rect("z")); val space0 = RectF(keys.testKind(PopKeys.Kind.SPACE)!!)
        turnOn()
        near(rect("e").height(), e0.height(), "e's height")
        near(rect("z").height(), z0.height(), "z's height")
        near(rect("1").height(), e0.height() * PopKeys.NUMBER_ROW_HEIGHT, "a digit is a bit shorter than a letter (voicebar-6j9m)")
        val space = keys.testKind(PopKeys.Kind.SPACE)!!
        near(space.height(), space0.height(), "space's height")
        near(space.bottom, space0.bottom, "space stays where the thumbs are")
        near(rect("z").top, z0.top, "z stays put; the panel grows upward")
    }

    @Test fun theBottomRowKeepsItsHeightAndVerticalPositionWhenPagingWithTheRowOn() {
        turnOn()
        val space = RectF(keys.testKind(PopKeys.Kind.SPACE)!!)
        val page = RectF(rect("?123"))
        val letterH = rect("e").height()
        tapKind(PopKeys.Kind.PAGE)
        assertEquals(PopKeys.Page.NUMBERS, keys.page)
        val numbersSpace = keys.testKind(PopKeys.Kind.SPACE)!!
        near(numbersSpace.top, space.top, "Space's top")
        near(numbersSpace.bottom, space.bottom, "Space's bottom")
        assertTrue(space.width() > numbersSpace.width(), "the removed Menu key gives Space room on letters")
        assertEquals(page, rect("ABC"), "ABC where ?123 was")
        // ?123 has the number row too: its symbol rows are the letters' height
        near(rect("@").height(), letterH, "@'s height")
    }

    @Test fun theBandAndItsInverseAgree() {
        for (room in listOf(80f, 134f, 164f, 260f)) {
            val band = PopKeys.numberRowBand(room, PopKeys.ROW_GAP_DP, PopKeys.LETTER_ROW_EXTRA_GAP_DP)
            near(PopKeys.roomWithoutNumberRow(room + band, PopKeys.ROW_GAP_DP, PopKeys.LETTER_ROW_EXTRA_GAP_DP), room, "room $room")
            // the band grows a quarter as fast as the room: the grip's scale
            val more = PopKeys.numberRowBand(room + 4f, PopKeys.ROW_GAP_DP, PopKeys.LETTER_ROW_EXTRA_GAP_DP)
            near((4f + more - band) / 4f, PopKeys.NUMBER_ROW_GROWTH, "growth at $room")
        }
        assertEquals(0f, PopKeys.numberRowExtraDp(0f))
    }

    @Test fun holdingADigitOffersGboardsSuperscriptAndFractions() {
        turnOn()
        val r = rect("1")
        keys.down(0, r.centerX(), r.centerY()); elapse()
        assertEquals(PopKeys.DIGIT_HOLDS.getValue("1").length, assertNotNull(keys.testChoices(0)).size)
        keys.up(0, r.centerX(), r.centerY())
        assertEquals(listOf("¹"), out, "let go where it opened: the superscript")
        // sliding to the far end of 0's: ∅
        out.clear()
        val z = rect("0")
        keys.down(1, z.centerX(), z.centerY()); elapse()
        val far = keys.testChoices(1)!!.maxBy { kotlin.math.abs(it.centerX() - z.centerX()) }
        keys.move(1, far.centerX(), far.centerY()); keys.up(1, far.centerX(), far.centerY())
        assertEquals(1, out.size)
        assertTrue(out.single() in PopKeys.DIGIT_HOLDS.getValue("0").drop(1).map { it.toString() })
    }

    @Test fun withTheRowUpTheTopLettersHoldsDropTheirDigits() {
        turnOn()
        fun holds(letter: String, id: Int): List<RectF>? {
            val r = rect(letter); keys.down(id, r.centerX(), r.centerY()); elapse()
            return keys.testChoices(id).also { keys.up(id, r.centerX(), r.centerY()) }
        }
        out.clear()
        assertEquals(1, holds("q", 0)?.size, "just /")
        assertEquals(listOf("/"), out)
        out.clear()
        assertNull(holds("w", 1), "nothing to hold for")
        assertEquals(listOf("w"), out, "a hold with nothing to offer types the letter")
        assertEquals("èéêëēęė".length, holds("e", 2)?.size, "e's accents, no 3")
        // the rows below keep theirs
        assertEquals("@àáâäæãåā".length, holds("a", 3)?.size)
    }

    @Test fun aTapLowUnderALetterOverSpaceIsStillThatLetter() {
        turnOn()
        val b = rect("b")
        keys.down(0, b.centerX(), b.bottom + 3f); keys.up(0, b.centerX(), b.bottom + 3f)
        assertEquals(listOf("b"), out)
    }

    @Test fun swipeTypingStillSeesAllTheLetters() {
        turnOn()
        val h = rect("h"); val l = rect("l"); val o = rect("o")
        keys.down(0, h.centerX(), h.centerY())
        var t = 0L
        for (p in listOf(l, o)) for (i in 1..8) {
            val f = i / 8f
            keys.move(0, h.centerX() + (p.centerX() - h.centerX()) * f, h.centerY() + (p.centerY() - h.centerY()) * f, time = t + i * 16L)
        }
        keys.up(0, o.centerX(), o.centerY(), time = 400L)
        assertEquals(1, swipes.size, "a swipe across the letters, the number row up")
        assertEquals(52, swipes.single().size)
    }

    @Test fun theGripKeepsThePanelUnderTheFingerWithTheRowOn() {
        turnOn()
        val handle = keys.testHandle
        keys.down(0, handle.centerX(), handle.centerY())
        elapse()
        assertTrue(keys.resizing)
        keys.move(0, handle.centerX(), handle.centerY() - 50f)
        // the panel grows NUMBER_ROW_GROWTH times its set height: 50 of panel is 50 / growth of height
        assertTrue(kotlin.math.abs(PopKeys.DEFAULT_HEIGHT_DP + 50f / PopKeys.NUMBER_ROW_GROWTH - height) <= 1f, "height $height")
        keys.up(0, handle.centerX(), handle.centerY() - 50f)
    }
}
