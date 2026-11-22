package com.ryderdavid.voicebar

import android.content.Context
import android.graphics.RectF
import android.os.Bundle
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ryderdavid.voicebar.voice.TapDecoder
import com.ryderdavid.voicebar.voice.TapEvidence
import com.ryderdavid.voicebar.voice.TapTrail
import com.ryderdavid.voicebar.voice.TapWindow
import com.ryderdavid.voicebar.voice.WordSuggester
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.ceil

/** Synthetic PopKeys and lexical work on Android, with a detached editor and no active IME. */
@RunWith(AndroidJUnit4::class)
class TapAccuracyOnDeviceTest {
    @Test fun warmDetachedComparison() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        assumeTrue(context.packageName.endsWith(".semanticprobe"))
        val lines = context.assets.open("words_en.txt").bufferedReader().use { it.readLines() }.filter { '\t' in it }
        val dictionary = WordSuggester(lines.map { it.substringBefore('\t') },
            freqs = IntArray(lines.size) { lines[it].substringAfter('\t').trim().toInt() },
            spelling = context.assets.open("spelling_en.txt").bufferedReader().use { it.readLines() })
        for (width in listOf(411, 750)) for (cadence in listOf(35L, 80L)) for (candidate in listOf(false, true)) {
            lateinit var result: String
            instrumentation.runOnMainSync {
                val probe = Probe(context, dictionary, width, cadence, candidate)
                repeat(8) { probe.trial(collect = false) }
                repeat(34) { probe.trial(collect = true) }
                result = probe.result()
            }
            instrumentation.sendStatus(2, Bundle().apply { putString("tapProbe", result) })
        }
    }

    private class Probe(context: Context, private val dictionary: WordSuggester, private val widthDp: Int,
        private val cadence: Long, private val candidate: Boolean) : PopKeys.Host {
        private val density = context.resources.displayMetrics.density
        private val editor = EditText(context)
        private val connection = editor.onCreateInputConnection(EditorInfo())!!
        private val keys = PopKeys(this)
        private val trail = TapTrail()
        private val window = TapWindow()
        private val decoder = TapDecoder(dictionary)
        private var revision = 0L
        private var stamp = 1_000L
        private var fixed: TapDecoder.Edit? = null
        private var lastBoundary = ""
        private var editorNanos = 0L
        private val owned = ArrayList<Long>()
        private val editorTimes = ArrayList<Long>()
        private var slips = 0
        private var available = 0
        private var wrong = 0
        private var automatic = 0
        private var rawMismatch = 0

        init {
            keys.swipeEnabled = false
            keys.layout(RectF(0f, -280f * density, widthDp * density, 0f))
        }

        override fun dp(v: Float) = density * v
        override fun post(r: Runnable, delayMs: Long) {}
        override fun cancel(r: Runnable) {}
        override fun invalidate() {}
        override fun haptic(type: Int) {}
        override fun key(key: Bar.Key, repeat: Boolean) {}
        override fun suggest(word: String) {}
        override fun close() {}
        override fun menu(anchor: RectF) {}
        override fun gboard() {}
        override fun type(text: String) = commit(text, null)
        override fun typeTap(text: String, evidence: TapEvidence) = commit(text, evidence)

        private fun commit(text: String, contact: TapEvidence?) {
            val before = editor.text.toString()
            val word = WordSuggester.currentWord(before)
            val correction = fixed.takeIf { text == " " }
            val started = System.nanoTime()
            val ok = if (correction == null) connection.commitText(text, 1)
            else SemanticEdit.replaceTail(connection, correction.source, "${correction.replacement} ")
            editorNanos += System.nanoTime() - started
            check(ok)
            val from = revision++
            if (candidate) window.committed(before, text, contact.takeIf { correction == null }, from, revision)
            if (text == " ") {
                lastBoundary = word.takeIf { correction == null }.orEmpty()
                trail.clear()
            } else if (text.single().isLetter()) trail.typed(word, text.single(), contact?.measured)
            val current = editor.text.toString()
            val token = WordSuggester.currentWord(current)
            val layout = contact?.layout
            val taps = trail.forWord(token)
            val single = if (layout == null || taps == null) null else dictionary.correct(token, taps, layout)
            val join = dictionary.joinSlip(lastBoundary, token)
            val legacy = when {
                join != null && (single == null || !dictionary.known(lastBoundary)) -> TapDecoder.Edit("$lastBoundary $token", join)
                single != null -> TapDecoder.Edit(token, single)
                else -> dictionary.splitSlip(token)?.let { TapDecoder.Edit(token, it) }
            }
            val decision = if (candidate) window.active(current, revision)?.let { decoder.decode(it, legacy) } else null
            fixed = if (decision == null) legacy else decision.automatic?.edit
            val fallback = dictionary.suggest(token)
            val alternatives = decision?.strip()?.map { it.replacement }
                ?: fixed?.let { listOf(it.replacement, token) }.orEmpty()
            keys.suggestions = (alternatives + fallback).distinct().take(3)
            keys.letterOdds = dictionary.nextLetters(token)
            keys.spaceOdds = dictionary.endOdds(token)
        }

        fun trial(collect: Boolean) {
            editor.setText(""); editor.setSelection(0)
            dictionary.load(null)
            fixed = null; lastBoundary = ""; window.clear(); trail.clear()
            keys.letterOdds = null; keys.spaceOdds = null
            for (token in listOf("the", "ine", "you", "ma", "kde", "was", "too", "roght")) {
                val prefix = editor.text.toString()
                for ((i, ch) in token.withIndex()) {
                    val toward = when (token) {
                        "ine" -> if (i == 0) 'o' else null
                        "kde" -> if (i == 0) 'j' else null
                        "roght" -> if (i == 0) 't' else if (i == 1) 'i' else null
                        else -> null
                    }
                    tap(ch, toward, fraction = if (token == "roght") .60f else .46f, collect = collect)
                }
                if (collect && editor.text.toString() != prefix + token) rawMismatch++
                val expected = when (token) { "ine" -> "one"; "kde" -> "made"; "roght" -> "tight"; else -> null }
                val literal = editor.text.toString() + " "
                if (collect && expected != null) {
                    slips++
                    if (expected in keys.suggestions) available++
                }
                tap(' ', edge = token == "ma", collect = collect)
                if (collect && editor.text.toString() != literal) {
                    automatic++
                    if (expected == null || !editor.text.toString().endsWith("$expected ")) wrong++
                }
            }
        }

        private fun tap(ch: Char, toward: Char? = null, fraction: Float = 0f, edge: Boolean = false, collect: Boolean) {
            val key = keys.testKey(ch.toString())!!
            val other = toward?.let { keys.testKey(it.toString()) }
            if (other != null) keys.letterOdds = FloatArray(26) { if (it == ch - 'a') 1f else 0f }
            if (edge) keys.spaceOdds = .99f
            val x = key.centerX() + fraction * ((other?.centerX() ?: key.centerX()) - key.centerX())
            val y = if (edge) key.top + density else key.centerY()
            val before = editorNanos
            val start = System.nanoTime()
            keys.down(7, x, y, time = stamp)
            keys.up(7, x, y, time = stamp + 8)
            val total = System.nanoTime() - start
            stamp += cadence
            if (collect) {
                val editing = editorNanos - before
                owned += (total - editing).coerceAtLeast(0L)
                editorTimes += editing
            }
        }

        fun result(): String {
            assertTrue(owned.size >= 1_000)
            fun percentile(values: List<Long>, p: Double): Long = values.sorted()[ceil(values.size * p).toInt() - 1] / 1_000
            val mode = if (candidate) "candidate" else "baseline"
            return "mode=$mode width_dp=$widthDp cadence_ms=$cadence samples=${owned.size} " +
                "keyboard_us_p95=${percentile(owned, .95)} keyboard_us_p99=${percentile(owned, .99)} " +
                "editor_us_p95=${percentile(editorTimes, .95)} editor_us_p99=${percentile(editorTimes, .99)} " +
                "trials=34 scripted_slips=$slips available=$available automatic=$automatic wrong=$wrong raw_fixture_mismatch=$rawMismatch"
        }
    }
}
