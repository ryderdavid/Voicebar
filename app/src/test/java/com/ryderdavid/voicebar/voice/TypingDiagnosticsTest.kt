package com.ryderdavid.voicebar.voice

import com.ryderdavid.voicebar.voice.TypingDiagnostics.Bucket
import com.ryderdavid.voicebar.voice.TypingDiagnostics.Event
import com.ryderdavid.voicebar.voice.TypingDiagnostics.Timing
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TypingDiagnosticsTest {
    @Test fun disabledAndPrivateSamplesHaveNoEffect() {
        var now = 1L
        val sink = TypingDiagnostics(now = { now })
        sink.record(true, Event.EDGE)
        assertEquals(0L, sink.begin(true))
        sink.enabled = true
        assertEquals(0L, sink.begin(false))
        sink.record(false, Event.CENTER)
        val start = sink.begin(true)
        now += 8_000_000
        sink.end(start, false, Timing.KEYBOARD)
        assertEquals(TypingDiagnostics.Totals(emptyMap(), emptyMap()), sink.totals())
        sink.end(start, true, Timing.KEYBOARD, Event.CENTER)
        assertEquals(mapOf(Event.CENTER to 1), sink.totals().events)
        sink.enabled = false
        assertEquals(TypingDiagnostics.Totals(emptyMap(), emptyMap()), sink.totals())
    }

    @Test fun budgetCapsCountersAndHistogramsTogether() {
        var now = 1L
        val sink = TypingDiagnostics(budget = 3, now = { now }).apply { enabled = true }
        val start = sink.begin(true)
        now += 8_000_001
        sink.end(start, true, Timing.KEYBOARD, Event.GEOMETRIC_MATCH)
        sink.record(true, Event.EDGE)
        sink.record(true, Event.EDGE)
        sink.record(true, Event.CENTER)
        sink.end(start, true, Timing.EDITOR)
        assertEquals(0L, sink.begin(true))
        assertEquals(mapOf(Event.GEOMETRIC_MATCH to 1, Event.EDGE to 2), sink.totals().events)
        assertEquals(mapOf(Timing.KEYBOARD to mapOf(Bucket.MS_12 to 1)), sink.totals().timings)
    }

    @Test fun aggregateSchemaHasOnlyClosedCategoriesAndNoOrderedTrail() {
        fun report(order: List<Event>): TypingDiagnostics.Totals {
            val sink = TypingDiagnostics().apply { enabled = true }
            order.forEach { sink.record(true, it) }
            return sink.totals()
        }
        val events = listOf(Event.CENTER, Event.EDGE, Event.EDGE, Event.CLEANUP_STALE)
        assertEquals(report(events), report(events.reversed()))
        val record = TypingDiagnostics::class.java.methods.single { it.name == "record" }
        val end = TypingDiagnostics::class.java.methods.single { it.name == "end" }
        assertTrue(record.parameterTypes.contentEquals(arrayOf(Boolean::class.javaPrimitiveType, Event::class.java)))
        assertTrue(end.parameterTypes.contentEquals(arrayOf(Long::class.javaPrimitiveType, Boolean::class.javaPrimitiveType, Timing::class.java, Event::class.java)))
    }
}
