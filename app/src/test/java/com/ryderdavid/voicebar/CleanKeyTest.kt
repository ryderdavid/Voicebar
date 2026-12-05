package com.ryderdavid.voicebar

import android.graphics.RectF
import com.ryderdavid.voicebar.voice.TapEvidence
import com.ryderdavid.voicebar.voice.TypingCleanup
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** voicebar-bw3: after a pause the space bar gives up its right end to the cleanup key. */
@RunWith(RobolectricTestRunner::class)
class CleanKeyTest {
    private val out = mutableListOf<String>()
    private lateinit var keys: PopKeys

    @Before fun setUp() {
        keys = PopKeys(object : PopKeys.Host {
            override fun dp(v: Float) = v
            override fun post(r: Runnable, delayMs: Long) {}
            override fun cancel(r: Runnable) {}
            override fun invalidate() {}
            override fun haptic(type: Int) {}
            override fun type(text: String) { out += "type:$text" }
            override fun typeTap(text: String, evidence: TapEvidence) { out += "type:$text" }
            override fun key(key: Bar.Key, repeat: Boolean) {}
            override fun suggest(word: String) {}
            override fun close() {}
            override fun menu(anchor: RectF) {}
            override fun gboard() {}
            override fun cleanup() { out += "cleanup" }
        })
        keys.layout(RectF(0f, -230f, 440f, 50f))
    }

    private fun tapAt(r: RectF) { keys.down(0, r.centerX(), r.centerY()); keys.up(0, r.centerX(), r.centerY()) }

    @Test fun theKeyTakesTheSpaceBarsRightEnd() {
        val space = RectF(assertNotNull(keys.testKind(PopKeys.Kind.SPACE)))
        assertNull(keys.testKind(PopKeys.Kind.CLEAN))
        keys.clean = PopKeys.Clean.READY
        val shorter = assertNotNull(keys.testKind(PopKeys.Kind.SPACE))
        val clean = assertNotNull(keys.testKind(PopKeys.Kind.CLEAN))
        // (one more gap in the row: the keys beside it move by under a gap)
        assertEquals(space.left, shorter.left, 3f)
        assertTrue(shorter.right < space.right && clean.left >= shorter.right && clean.right <= space.right + 3f)
        keys.clean = PopKeys.Clean.OFF
        assertEquals(space.right, assertNotNull(keys.testKind(PopKeys.Kind.SPACE)).right, 0.5f)
        assertNull(keys.testKind(PopKeys.Kind.CLEAN))
    }

    @Test fun aTapCleansOnlyWhenReady() {
        keys.clean = PopKeys.Clean.READY
        val clean = RectF(assertNotNull(keys.testKind(PopKeys.Kind.CLEAN)))
        tapAt(clean)
        assertEquals(listOf("cleanup"), out)
        keys.clean = PopKeys.Clean.BUSY
        tapAt(clean)
        assertEquals(listOf("cleanup"), out)
    }

    @Test fun theKeysArentRebuiltUnderAFinger() {
        val space = RectF(assertNotNull(keys.testKind(PopKeys.Kind.SPACE)))
        keys.down(0, space.right - 5f, space.centerY())
        keys.clean = PopKeys.Clean.READY
        assertNull(keys.testKind(PopKeys.Kind.CLEAN))
        keys.up(0, space.right - 5f, space.centerY())
        assertEquals(listOf("type: "), out)
        assertNotNull(keys.testKind(PopKeys.Kind.CLEAN))
    }

    @Test fun onlyOnTheLetters() {
        keys.clean = PopKeys.Clean.READY
        tapAt(RectF(assertNotNull(keys.testKey("?123"))))
        assertNull(keys.testKind(PopKeys.Kind.CLEAN))
    }

    @Test fun itSendsEverythingTypedBeforeTheCursor() {
        val text = "hey can we meet tmrw  "
        val s = assertNotNull(TypingCleanup.whole(text, 100))
        assertEquals("hey can we meet tmrw", s.text)
        assertEquals(100 - text.length, s.start)
        assertEquals(0 until 20, s.range(text, 100))
        assertNull(TypingCleanup.whole("  hello ", 8))
    }

    @Test fun aLongTextStartsAtABoundary() {
        val text = "x".repeat(3000) + " cut off here. " + "word ".repeat(200)
        val before = text.takeLast(TypingCleanup.MAX_INPUT)
        val s = assertNotNull(TypingCleanup.whole(before, text.length))
        assertTrue(s.text.startsWith("word"))
        assertNotNull(s.range(before, text.length))
        // with no boundary in what was read, nothing is sent rather than half a sentence
        assertNull(TypingCleanup.whole("word ".repeat(400), 5000))
    }
}
