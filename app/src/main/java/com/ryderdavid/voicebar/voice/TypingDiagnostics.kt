package com.ryderdavid.voicebar.voice

import android.os.SystemClock

/** Opt-in, bounded local aggregates. There is no per-event log or persistence. */
internal class TypingDiagnostics(
    private val budget: Int = 16_384,
    private val now: () -> Long = SystemClock::elapsedRealtimeNanos,
) {
    enum class Event {
        INELIGIBLE, PROTECTED, CAP_REACHED, NO_CANDIDATE, AMBIGUOUS, LOCAL, CONTEXTUAL, LEGACY,
        GEOMETRIC_MATCH, GEOMETRIC_OVERRIDE, CENTER, EDGE, ROLLOVER, BOUNDARY_MISSING,
        BOUNDARY_CENTER, BOUNDARY_EDGE, ONE_EDIT, TWO_NEIGHBORS, SPLIT, JOIN, JOIN_PLUS_EDIT,
        MARGIN_LOW, MARGIN_HIGH, RANK_ONE, RANK_TWO_OR_THREE, RANK_LOWER,
        STALE_EDITOR, STALE_LEXICON, TOUCH_ACTIVE, EXPIRED, STRIP_LITERAL, STRIP_MANUAL,
        STRIP_AUTOMATIC, STRIP_COMPLETION, STRIP_PREDICTION, ACCEPTED_MANUAL, ACCEPTED_SPACE,
        EDIT_REJECTED, UNDONE, CLEANUP_APPLIED, CLEANUP_STALE,
    }

    enum class Timing { LOCAL_CORRECTION, PREFIX, KEYBOARD, EDITOR, FRAME, MODEL, CLEANUP }

    enum class Bucket(val maxMicros: Long) {
        US_250(250), US_500(500), MS_1(1_000), MS_2(2_000), MS_4(4_000), MS_6(6_000),
        MS_8(8_000), MS_12(12_000), MS_16(16_000), MS_24(24_000), MS_32(32_000),
        MS_64(64_000), MS_128(128_000), SLOWER(Long.MAX_VALUE),
    }

    data class Totals(val events: Map<Event, Int>, val timings: Map<Timing, Map<Bucket, Int>>)

    private val events = IntArray(Event.entries.size)
    private val timings = Array(Timing.entries.size) { IntArray(Bucket.entries.size) }
    private var remaining = budget

    @get:Synchronized
    @set:Synchronized
    var enabled = false
        set(value) {
            if (field == value) return
            field = value
            if (!value) {
                events.fill(0)
                for (histogram in timings) histogram.fill(0)
            }
        }

    @Synchronized fun begin(allowed: Boolean): Long = if (enabled && allowed && remaining > 0) now() else 0L

    @Synchronized fun record(allowed: Boolean, event: Event) {
        if (enabled && allowed && remaining > 0) {
            remaining--
            events[event.ordinal]++
        }
    }

    @Synchronized fun end(start: Long, allowed: Boolean, timing: Timing, event: Event? = null) {
        if (start != 0L) duration(allowed, timing, now() - start, event)
    }

    @Synchronized fun duration(allowed: Boolean, timing: Timing, elapsedNanos: Long, event: Event? = null) {
        if (!enabled || !allowed || remaining <= 0) return
        remaining--
        val nanos = elapsedNanos.coerceAtLeast(0)
        val bucket = Bucket.entries.first { it == Bucket.SLOWER || nanos <= it.maxMicros * 1_000 }
        timings[timing.ordinal][bucket.ordinal]++
        if (event != null) events[event.ordinal]++
    }

    @Synchronized fun totals(): Totals = Totals(
        Event.entries.filter { events[it.ordinal] > 0 }.associateWith { events[it.ordinal] },
        Timing.entries.mapNotNull { timing ->
            val counts = timings[timing.ordinal]
            Bucket.entries.filter { counts[it.ordinal] > 0 }.associateWith { counts[it.ordinal] }
                .takeIf { it.isNotEmpty() }?.let { timing to it }
        }.toMap(),
    )
}
