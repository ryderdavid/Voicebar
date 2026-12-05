package com.ryderdavid.voicebar

import android.graphics.RectF
import com.ryderdavid.voicebar.voice.TapEvidence
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** voicebar-55y: the shortcut row above the suggestions. */
@RunWith(RobolectricTestRunner::class)
class QuickRowTest {
    private val out = mutableListOf<String>()
    private var row = QuickKey.DEFAULT
    private var selection = false
    private var pasteable = true
    private var suggestionsOn = true

    private val keys = PopKeys(object : PopKeys.Host {
        override fun dp(v: Float) = v
        override fun post(r: Runnable, delayMs: Long) {}
        override fun cancel(r: Runnable) {}
        override fun invalidate() {}
        override fun haptic(type: Int) {}
        override fun type(text: String) { out += "type:$text" }
        override fun typeTap(text: String, evidence: TapEvidence) { out += "type:$text" }
        override fun key(key: Bar.Key, repeat: Boolean) {}
        override fun suggest(word: String) { out += "suggest:$word" }
        override fun close() {}
        override fun menu(anchor: RectF) {}
        override fun gboard() {}
        override fun quickKeys() = row
        override fun quick(key: QuickKey?, anchor: RectF) { out += "quick:${key?.pref ?: "more"}" }
        override fun hasSelection() = selection
        override fun canPaste() = pasteable
        override fun showSuggestions() = suggestionsOn
    })

    private fun layout() = keys.layout(RectF(0f, -262f, 440f, 50f))
    private fun rect(k: QuickKey?) = keys.testQuickRects.first { it.first == k }.second
    private fun tapAt(r: RectF) { keys.down(0, r.centerX(), r.centerY()); keys.up(0, r.centerX(), r.centerY()) }

    @Test fun theRowSitsBetweenTheHandleAndTheSuggestions() {
        row = emptyList(); layout()
        val stripTop = keys.testStrip.top
        assertTrue(keys.testQuickRects.isEmpty(), "no row, no room")
        row = QuickKey.DEFAULT; layout()
        assertEquals(stripTop + PopKeys.QUICK_DP, keys.testStrip.top, 0.5f, "the suggestions move down by the row")
        val r = rect(QuickKey.SELECT_ALL)
        assertEquals(stripTop, r.top, 0.5f)
        assertEquals(PopKeys.QUICK_DP, r.height(), 0.5f)
    }

    @Test fun editKeysLeftFilterAndMoreAtTheRightEnd() {
        layout()
        val order = keys.testQuickRects.sortedBy { it.second.left }.map { it.first }
        assertEquals(listOf(QuickKey.SELECT_ALL, QuickKey.CUT, QuickKey.COPY, QuickKey.PASTE, QuickKey.UNDO, QuickKey.FILTER, null), order)
        assertEquals(440f - 6f, rect(null).right, 0.5f, "⋯ at the keys' right edge")
        assertEquals(rect(null).left, rect(QuickKey.FILTER).right, 0.5f)
    }

    @Test fun cutAndCopyNeedASelectionAndPasteSomethingToPaste() {
        layout()
        tapAt(rect(QuickKey.CUT)); tapAt(rect(QuickKey.COPY))
        assertTrue(out.isEmpty(), "dimmed: nothing happens")
        selection = true
        tapAt(rect(QuickKey.COPY))
        pasteable = false
        tapAt(rect(QuickKey.PASTE))
        tapAt(rect(QuickKey.SELECT_ALL)); tapAt(rect(QuickKey.FILTER)); tapAt(rect(null))
        assertEquals(listOf("quick:copy", "quick:select_all", "quick:filter", "quick:more"), out)
    }

    @Test fun aSlideOffAKeyDoesNothing() {
        layout()
        val r = rect(QuickKey.UNDO)
        keys.down(0, r.centerX(), r.centerY()); keys.up(0, r.centerX(), r.bottom + 30f)
        assertTrue(out.isEmpty())
    }

    @Test fun suggestionsTurnedOffLeaveTheStripEmpty() {
        layout()
        keys.suggestions = listOf("me.", "me", "me!")
        suggestionsOn = false
        tapAt(keys.testSlot(1))
        assertTrue(out.isEmpty(), "$out")
        suggestionsOn = true
        tapAt(keys.testSlot(1))
        assertTrue(out.single().startsWith("suggest:"), "$out")
    }

    @Test fun savedKeysParseAndCapAtSix() {
        assertEquals(QuickKey.DEFAULT, QuickKey.parse(null))
        assertEquals(listOf(QuickKey.PASTE, QuickKey.UNDO), QuickKey.parse("paste,undo,nonsense,paste"))
        assertEquals(6, QuickKey.parse(QuickKey.entries.joinToString(",") { it.pref }).size)
        assertNull(QuickKey.parse("").firstOrNull())
    }
}
