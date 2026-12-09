package com.ryderdavid.voicebar.voice

import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class TapLogTest {
    private val grid = KeyGrid(FloatArray(52) { if (it % 2 == 0) 100f + it * 10f else 500f }, 100f, 120f)

    @Test fun wordsAreKeptWithWhereTheTapsLanded() {
        val f = File.createTempFile("taplog", ".jsonl")
        val log = TapLog(f)
        val c = grid.centers
        // 'a' tapped 20 px right and 12 px low of its middle; 'b' dead centre
        log.record("ab", null, listOf(Tap(c[0] + 20f, c[1] + 12f), Tap(c[2], c[3])), grid, 240)
        log.record("teh", "the", null, grid, 300)
        log.undone("teh", "the")
        val s = log.summary()
        assertTrue(s.contains("2 words kept"), s)
        assertTrue(s.contains("1 autocorrected"), s)
        assertTrue(s.contains("1 taken back"), s)
        assertTrue(s.contains("+0.10 right, +0.05 low"), s)
        f.delete()
    }

    @Test fun nothingIsKeptForOneLetterOrMismatchedTaps() {
        val f = File.createTempFile("taplog", ".jsonl")
        val log = TapLog(f)
        log.record("a", null, null, grid, 100)
        log.record("ab", null, listOf(Tap(1f, 1f)), grid, 100)
        assertTrue(log.summary().contains("1 words kept"))
        f.delete()
    }
}
