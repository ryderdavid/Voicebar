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

    // ---------------------------------------------------------------- the need for VoxLock

    private fun need() = VoxNeed(typical = 0.70f, near = 0.55f, noiseMargin = 0.5f, farMargin = 0.1f)

    @Test fun `a quiet room never needs VoxLock`() {
        val n = need()
        repeat(200) { i -> n.update(if (i % 3 == 0) 0.70f else 0.05f, speech = i % 3 == 0) }
        assertFalse(n.needed)
        assertNull(n.why)
    }

    @Test fun `background noise needs it, judged on a second of quiet`() {
        val n = need()
        repeat(VoxNeed.NOISE_WINDOWS - 1) { n.update(0.30f, speech = false) }
        assertFalse(n.needed)
        n.update(0.30f, speech = false)
        assertTrue(n.needed)
        assertTrue(n.why!!.contains("background noise"))
    }

    @Test fun `a door slam in the quiet isn't a noisy room`() {
        val n = need()
        repeat(60) { i -> n.update(if (i % 10 == 0) 0.9f else 0.05f, speech = false) }
        assertFalse(n.needed)
    }

    @Test fun `a quieter voice after the user has spoken needs it`() {
        val n = need()
        repeat(VoxNeed.NEAR_WINDOWS) { n.update(0.70f, speech = true) }
        repeat(VoxNeed.FAR_WINDOWS + VoxNeed.SMOOTH_WINDOWS) { n.update(0.30f, speech = true) }
        assertTrue(n.needed)
        assertTrue(n.why!!.contains("quieter voice"))
    }

    @Test fun `a dictation that's all whispers never counts as someone else`() {
        val n = need()
        repeat(300) { n.update(0.30f, speech = true) }
        assertFalse(n.needed)
    }

    @Test fun `a word trailing off isn't another voice`() {
        val n = need()
        repeat(40) { n.update(0.70f, speech = true) }
        repeat(6) { n.update(0.30f, speech = true) }
        repeat(40) { n.update(0.70f, speech = true) }
        assertFalse(n.needed)
    }

    // ---------------------------------------------------------------- VoxLock on spans only

    /** A pretend VoxLock: halves the audio, and counts what it's given. */
    private class FakeVox : Denoise {
        var ran = 0; var resets = 0; var flushes = 0
        override fun run(samples: FloatArray): FloatArray { ran += samples.size; return FloatArray(samples.size) { samples[it] / 2 } }
        override fun flush(): FloatArray { flushes++; return FloatArray(0) }
        override fun reset() { resets++ }
    }

    private fun stage(vox: FakeVox, mode: VoxLock.Mode, need: VoxNeed?, hot: () -> Boolean = { false }, sink: MutableList<FloatArray>) =
        VoxStage(vox, mode, need, emit = { sink += it }, hot = hot, level = { MicRecorder_level(it) })

    /** The keyboard's loudness scale (MicRecorder.level), kept here so the test needs no Android. */
    private fun MicRecorder_level(s: FloatArray): Float {
        val rms = kotlin.math.sqrt(s.sumOf { it.toDouble() * it } / s.size)
        return (((20 * kotlin.math.log10(rms.coerceAtLeast(1e-6))) + 50) / 40).toFloat().coerceIn(0f, 1f)
    }

    private fun run(st: VoxStage, marks: String) {
        val s = SpeechSpans(bySign, out = st::accept, onWindow = st::judge, lead = 1, tail = 1)
        audio(marks).forEach { s.accept(it) }
        s.flush(); st.endSpan()
    }

    @Test fun `always, VoxLock runs on speech only, silence goes on as silence of the same length`() {
        val vox = FakeVox(); val out = ArrayList<FloatArray>()
        val st = stage(vox, VoxLock.Mode.ALWAYS, null, sink = out)
        run(st, "......ssss......ss......")
        // speech 6 windows + lead 1 + tail 1 per span
        assertEquals((4 + 2 + 2 + 2) * w, vox.ran)
        assertEquals(2, vox.resets); assertEquals(2, vox.flushes)
        assertEquals(24 * w, out.sumOf { it.size })
        // nothing outside a span went through untouched: it's silence
        assertTrue(out.filter { a -> a.all { it == 0f } }.isNotEmpty())
        assertTrue(out.none { a -> a.any { it == -0.001f } })
    }

    @Test fun `automatic in a quiet room, VoxLock never runs and the audio goes on untouched`() {
        val vox = FakeVox(); val out = ArrayList<FloatArray>()
        val st = stage(vox, VoxLock.Mode.AUTOMATIC, need(), sink = out)
        run(st, "..........ssssssssss..........")
        assertEquals(0, vox.ran)
        assertEquals(30 * w, out.sumOf { it.size })
        assertTrue(st.summary().contains("not needed"))
    }

    @Test fun `automatic starts VoxLock once it's needed and keeps it for the dictation`() {
        val vox = FakeVox(); val out = ArrayList<FloatArray>()
        val n = need()
        val st = stage(vox, VoxLock.Mode.AUTOMATIC, n, sink = out)
        val s = SpeechSpans(bySign, out = st::accept, onWindow = st::judge, lead = 1, tail = 1)
        // a noisy room: loud quiet (level ~0.33) for a second and more, then speech
        repeat(40) { s.accept(FloatArray(w) { -0.02f }) }
        assertTrue(n.needed)
        repeat(5) { s.accept(win(1f)) }
        s.flush(); st.endSpan()
        assertTrue(vox.ran > 0)
        assertTrue(st.summary().contains("needed: background noise"))
    }

    @Test fun `hot pause, VoxLock doesn't run while the phone is hot`() {
        val vox = FakeVox(); val out = ArrayList<FloatArray>()
        val st = stage(vox, VoxLock.Mode.ALWAYS, null, hot = { true }, sink = out)
        run(st, "....ssss....")
        assertEquals(0, vox.ran)
        assertEquals(12 * w, out.sumOf { it.size })
    }
}
