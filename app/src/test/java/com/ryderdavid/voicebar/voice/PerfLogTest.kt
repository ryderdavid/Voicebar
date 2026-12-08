package com.ryderdavid.voicebar.voice

import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class PerfLogTest {
    private class Mem : UsageLog.Store {
        var json: String? = null
        override fun read() = json
        override fun write(json: String) { this.json = json }
    }

    @Test fun countsErrorsAndSummarizesOnlyTheGoodTimings() {
        val log = PerfLog(Mem())
        listOf(1000L, 1200L, 1100L, 3000L).forEach { log.record("m", true, it, 100) }
        log.record("m", false, 12_000, 0)
        val p = log.stats().single()
        assertEquals(5, p.calls)
        assertEquals(1, p.errors)
        assertEquals(0.2, p.errorRate, 1e-9)
        assertEquals(1200L, p.medianMs)       // of 1000, 1100, 1200, 3000: the upper middle
        assertEquals(3000L, p.slowMs)
        assertEquals(1200L, p.msPer100Chars)  // 100-character replies: the same as the time
    }

    @Test fun timePer100CharactersIsFairToLongAndShortReplies() {
        val log = PerfLog(Mem())
        log.record("fast", true, 1000, 200)   // 500 ms per 100
        log.record("slow", true, 1000, 50)    // 2000 ms per 100
        log.record("tiny", true, 1000, 2)     // counted as 20 characters, not 2
        val by = log.stats().associateBy { it.model }
        assertEquals(500L, by.getValue("fast").msPer100Chars)
        assertEquals(2000L, by.getValue("slow").msPer100Chars)
        assertEquals(5000L, by.getValue("tiny").msPer100Chars)
    }

    @Test fun onlyTheLastTimingsAreKeptAndTheCountsKeepGrowing() {
        val log = PerfLog(Mem())
        repeat(PerfLog.KEEP_SAMPLES + 50) { log.record("m", true, 5000, 100) }
        repeat(PerfLog.KEEP_SAMPLES) { log.record("m", true, 1000, 100) }
        val p = log.stats().single()
        assertEquals(2 * PerfLog.KEEP_SAMPLES + 50, p.calls)
        assertEquals(1000L, p.medianMs)       // the old slow ones have aged out
    }

    @Test fun theMostUsedModelComesFirstAndClearForgetsEverything() {
        val log = PerfLog(Mem())
        log.record("rare", true, 1, 10)
        repeat(3) { log.record("often", true, 1, 10) }
        assertEquals(listOf("often", "rare"), log.stats().map { it.model })
        log.clear()
        assertTrue(log.stats().isEmpty())
    }

    @Test fun aTimedCleanerNotesGoodFailedAndThrownCleanupsButNotNothingToClean() {
        val seen = mutableListOf<Triple<Boolean, Long, Int>>()
        var now = 0L
        var next: () -> String? = { "ok text" }
        var why: String? = null
        val inner = object : Cleaner {
            override fun clean(raw: String): String? { now += 2_000_000_000; return next() }
            override val problem get() = why
        }
        val c = TimedCleaner(inner, "m", { _, ok, ms, chars -> seen += Triple(ok, ms, chars) }, clock = { now })
        assertEquals("ok text", c.clean("hi"))
        next = { null }; why = "Gemini answered 500"
        assertEquals(null, c.clean("hi"))
        why = null
        assertEquals(null, c.clean("hi"))                 // nothing to clean: not counted
        next = { throw java.io.IOException("timeout") }
        assertFailsWith<java.io.IOException> { c.clean("hi") }
        assertEquals(listOf(Triple(true, 2000L, 7), Triple(false, 2000L, 0), Triple(false, 2000L, 0)), seen)
    }
}
