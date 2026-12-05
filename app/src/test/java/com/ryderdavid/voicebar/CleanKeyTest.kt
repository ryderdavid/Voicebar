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
            override fun voice() { out += "voice" }
        })
        keys.layout(RectF(0f, -230f, 440f, 50f))
    }

    private fun tapAt(r: RectF) { keys.down(0, r.centerX(), r.centerY()); keys.up(0, r.centerX(), r.centerY()) }

    @Test fun theKeySitsLeftOfTheMicWithDeadRoomBetween() {
        val strip = RectF(keys.testSlot(2))
        val mic = keys.testVoiceButton
        assertTrue(keys.testCleanButton.isEmpty)
        keys.clean = PopKeys.Clean.READY
        val clean = keys.testCleanButton
        assertEquals(mic.top, clean.top)
        assertTrue(clean.right <= mic.left - 20f, "at least 20 dp between the wand and the mic")
        assertTrue(keys.testSlot(2).right <= clean.left - 8f, "the suggestions make room, with a gap")
        assertTrue(keys.testSlot(2).right < strip.right)
        keys.clean = PopKeys.Clean.OFF
        assertTrue(keys.testCleanButton.isEmpty)
        assertEquals(strip.right, keys.testSlot(2).right, 0.5f)
    }

    @Test fun aTapCleansOnlyWhenReady() {
        keys.clean = PopKeys.Clean.READY
        val clean = keys.testCleanButton
        tapAt(clean)
        assertEquals(listOf("cleanup"), out)
        keys.clean = PopKeys.Clean.BUSY
        tapAt(clean)
        assertEquals(listOf("cleanup"), out)
    }

    @Test fun aTapBetweenTheWandAndTheMicDoesNothing() {
        keys.clean = PopKeys.Clean.READY
        val clean = keys.testCleanButton; val mic = keys.testVoiceButton
        val between = (clean.right + mic.left) / 2
        keys.down(0, between, clean.centerY()); keys.up(0, between, clean.centerY())
        val left = clean.left - 4f
        keys.down(0, left, clean.centerY()); keys.up(0, left, clean.centerY())
        assertTrue(out.isEmpty(), "$out")
        tapAt(mic)
        assertEquals(listOf("voice"), out)
    }

    @Test fun theSuggestionsWaitForTheFingerToLift() {
        val strip = RectF(keys.testSlot(2))
        val space = RectF(assertNotNull(keys.testKind(PopKeys.Kind.SPACE)))
        keys.down(0, space.centerX(), space.centerY())
        keys.clean = PopKeys.Clean.READY
        assertEquals(strip.right, keys.testSlot(2).right, 0.5f)
        keys.up(0, space.centerX(), space.centerY())
        assertEquals(listOf("type: "), out)
        assertTrue(keys.testSlot(2).right < strip.right)
    }

    @Test fun theNumberPageHasItToo() {
        keys.clean = PopKeys.Clean.READY
        tapAt(RectF(assertNotNull(keys.testKey("?123"))))
        assertTrue(!keys.testCleanButton.isEmpty, "the number page has the strip too")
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
