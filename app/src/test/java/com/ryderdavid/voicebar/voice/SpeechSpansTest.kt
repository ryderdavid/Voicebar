package com.ryderdavid.voicebar.voice

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** voicebar-495c: silence never reaches VoxLock, and VoxLock runs only when it's needed. */
class SpeechSpansTest {
    private val w = SpeechTest.WINDOW

    /** A window whose every sample is [v]: v > 0 is speech to [bySign]. */
    private fun win(v: Float) = FloatArray(w) { v }
    private val bySign = SpeechTest { it[0] > 0f }

    /** Windows as marks: 's' speech, '.' quiet. */
    private fun audio(marks: String) = marks.map { win(if (it == 's') 1f else -0.001f) }

    private fun spans(marks: String, lead: Int = 4, tail: Int = 10): String {
        val got = StringBuilder()
        val s = SpeechSpans(bySign, out = { _, inSpan -> got.append(if (inSpan) 'S' else '_') }, lead = lead, tail = tail)
        audio(marks).forEach { s.accept(it) }
        s.flush()
        return got.toString()
    }

    @Test fun `quiet stays out of spans, in order and none lost`() {
        assertEquals("__________", spans(".........."))
    }

    @Test fun `the lead-in before speech goes with it`() {
        // 6 quiet then speech: the last 4 quiet windows are the lead-in
        assertEquals("__" + "SSSS" + "SS", spans("......ss", tail = 0))
    }

    @Test fun `a short gap between words stays in the span, a long pause doesn't`() {
        // tail 3: a 2-window gap is kept; after 3 quiet windows the span ends
        assertEquals("SS" + "SS" + "SS" + "SSS" + "______", spans("ss..ss.........", lead = 0, tail = 3))
    }

    @Test fun `windows come out whole, a part window at the flush`() {
        val sizes = ArrayList<Int>()
        val s = SpeechSpans(bySign, out = { a, _ -> sizes += a.size }, lead = 2, tail = 0)
        s.accept(FloatArray(w * 3 + 100) { 1f })
        s.flush()
        assertEquals(listOf(w, w, w, 100), sizes)
    }

    @Test fun `every window is judged as it arrives, before the lead-in hold`() {
        val judged = StringBuilder()
        val out = StringBuilder()
        val s = SpeechSpans(bySign, out = { _, _ -> out.append('o') }, onWindow = { _, sp -> judged.append(if (sp) 's' else '.') }, lead = 4)
        audio("..").forEach { s.accept(it) }
        assertEquals("..", judged.toString())
        assertEquals("", out.toString()) // still held as a possible lead-in
    }

    // ---------------------------------------------------------------- VoxLock on spans only

    /** A pretend VoxLock: halves the audio, and counts what it's given. */
    private class FakeVox : Denoise {
        var ran = 0; var resets = 0; var flushes = 0
        override fun run(samples: FloatArray): FloatArray { ran += samples.size; return FloatArray(samples.size) { samples[it] / 2 } }
        override fun flush(): FloatArray { flushes++; return FloatArray(0) }
        override fun reset() { resets++ }
    }

    private fun stage(vox: FakeVox, hot: () -> Boolean = { false }, sink: MutableList<FloatArray>) =
        VoxStage(vox, emit = { sink += it }, hot = hot)

    private fun run(st: VoxStage, marks: String) {
        val s = SpeechSpans(bySign, out = st::accept, onWindow = st::judge, lead = 1, tail = 1)
        audio(marks).forEach { s.accept(it) }
        s.flush(); st.endSpan()
    }

    @Test fun `VoxLock runs on speech only, silence goes on as silence of the same length`() {
        val vox = FakeVox(); val out = ArrayList<FloatArray>()
        val st = stage(vox, sink = out)
        run(st, "......ssss......ss......")
        // speech 6 windows + lead 1 + tail 1 per span
        assertEquals((4 + 2 + 2 + 2) * w, vox.ran)
        assertEquals(2, vox.resets); assertEquals(2, vox.flushes)
        assertEquals(24 * w, out.sumOf { it.size })
        // nothing outside a span went through untouched: it's silence
        assertTrue(out.filter { a -> a.all { it == 0f } }.isNotEmpty())
        assertTrue(out.none { a -> a.any { it == -0.001f } })
    }

    @Test fun `hot pause, VoxLock doesn't run while the phone is hot`() {
        val vox = FakeVox(); val out = ArrayList<FloatArray>()
        val st = stage(vox, hot = { true }, sink = out)
        run(st, "....ssss....")
        assertEquals(0, vox.ran)
        assertEquals(12 * w, out.sumOf { it.size })
    }
}
