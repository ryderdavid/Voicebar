package com.ryderdavid.voicebar

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ryderdavid.voicebar.voice.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Actual bundled language model, isolated from the active keyboard and the user's editors. */
@RunWith(AndroidJUnit4::class)
class ContextTypingOnDeviceTest {
    @Test fun conservativeContextCorrections() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assumeTrue(context.packageName.endsWith(".semanticprobe"))
        val lines = context.assets.open("words_en.txt").bufferedReader().use { it.readLines() }
        val dictionary = WordSuggester(lines.map { it.substringBefore('\t') },
            freqs = IntArray(lines.size) { lines[it].substringAfter('\t', "1").toIntOrNull() ?: 1 },
            spelling = context.assets.open("spelling_en.txt").bufferedReader().use { it.readLines() })
        val stronger = InstrumentationRegistry.getArguments().getString("strongerModel") == "true"
        val model: WordLm = if (stronger) SmolLm.load(context) else FutoContextLm.load(context)
        try {
            val scored = object : WordLm {
                override val name = model.name
                override fun score(before: String, candidates: List<String>): FloatArray? = model.score(before, candidates)?.also {
                    android.util.Log.i("ContextTypingProbe", "SCORE $before :: ${candidates.zip(it.toList())}")
                }
                override fun close() {}
            }
            val failures = mutableListOf<String>()
            val cases = listOf(
                Triple("This is a test is the keyboard", "is", "of"),
                Triple("This is a test is the keyboard ", "is", "of"),
                Triple("This is a test of the keyboard", "is", null),
                Triple("This is the keyboard I use every day ", "is", null),
                Triple("The first test is the keyboard test ", "is", null),
                Triple("The test is on the keyboard ", "is", null),
                Triple("This is a test on the keyboard ", "on", null),
                Triple("This is a test by the keyboard ", "by", null),
                Triple("The switch is by the keyboard ", "by", null),
                Triple("I left it on the keyboard ", "on", null),
                Triple("This is a test of the keyboard even thought that is obviously the correct phrase", "thought", "though"),
                Triple("Even thought that is obviously the correct phrase", "thought", "though"),
                Triple("I even thought that was the correct phrase ", "thought", null),
                Triple("I thought that was the correct phrase ", "thought", null),
                Triple("I thought that the keyboard was working ", "thought", null),
                Triple("I never thought that this would be easy ", "thought", null),
                Triple("This is a test of the keyboard even though that is obvious ", "though", null),
                Triple("But my good I'm ready to be done with this", "good", "god"),
                Triple("But my good friend is ready to be done with this", "good", null),
                Triple("I put my good shoes by the front door ", "good", null),
                Triple("I am soooooo ready to fo home", "fo", "go"),
                Triple("I am soooooo ready to fo home ", "fo", "go"),
                Triple("I am soooooo ready to go home", "go", null),
                Triple("Please send a massage to the team ", "massage", "message"),
                Triple("Please book a massage for the evening ", "massage", null),
                // "came for" also fits: abstain when plausible alternatives are close.
                Triple("He came form the local office ", "form", null),
                // Known model limitation: its right-context scores favor the wrong alternative.
                // The guard must abstain instead of silently changing this to "for".
                Triple("The train arrived form New York ", "form", null),
                Triple("Please fill the form with your name ", "form", null),
                Triple("I opened Chrome on the computer ", "Chrome", null),
                Triple("I enjoyed a massage at the spa ", "massage", null),
                Triple("Please open Brave on the computer ", "Brave", null),
                Triple("We talked about Mars at the meeting ", "Mars", null),
                Triple("I bought a phone for my mother ", "phone", null),
                Triple("Please send the file to the team ", "file", null),
            )
            for ((sentence, word, expected) in cases) {
                val target = ContextTypingCheck.targets(sentence, dictionary::known).lastOrNull { it.word == word }
                if (target == null) {
                    if (expected != null) failures += "$sentence did not select $word for correction"
                    continue
                }
                if (stronger && word == "is" && expected == "of") {
                    for (earlier in ContextTypingCheck.targets(sentence, dictionary::known).takeWhile { it.start < target.start }) {
                        val options = dictionary.contextCandidates(earlier.word, model.predict(earlier.left, 6).orEmpty().map { it.first })
                        assertNull("An earlier correct word must stay intact", ContextTypingCheck.choose(earlier, options, model) { true })
                    }
                }
                val start = android.os.SystemClock.uptimeMillis()
                val candidates = dictionary.contextCandidates(word, model.predict(target.left, 6).orEmpty().map { it.first })
                android.util.Log.i("ContextTypingProbe", "CANDIDATES $word: $candidates")
                val proposal = ContextTypingCheck.choose(target, candidates, scored) {
                    android.os.SystemClock.uptimeMillis() - start < if (stronger) 1500 else 350
                }
                android.util.Log.i("ContextTypingProbe", "$word -> ${proposal?.replacement}; ms=${android.os.SystemClock.uptimeMillis() - start}")
                // The fallback's weak evidence cannot resolve these real-word typos.
                // Smol must pass the positive regressions; the fallback must abstain.
                val allowed = when {
                    !stronger && word == "good" && expected == "god" -> setOf(null)
                    !stronger && word == "is" && expected == "of" -> setOf(null)
                    stronger && word == "form" && ("came form" in sentence || "arrived form" in sentence) -> setOf(null, "from")
                    else -> setOf(expected)
                }
                if (proposal?.replacement !in allowed) failures += "$sentence expected $allowed got ${proposal?.replacement}"
                if (expected != null && proposal != null) {
                    InstrumentationRegistry.getInstrumentation().runOnMainSync {
                        val editor = android.widget.EditText(context).apply {
                            inputType = android.text.InputType.TYPE_CLASS_TEXT
                            setText(sentence); setSelection(sentence.length)
                        }
                        val ic = editor.onCreateInputConnection(android.view.inputmethod.EditorInfo())!!
                        val change = SemanticEdit.applyContext(ic, proposal)
                        assertNotNull(change)
                        assertEquals(sentence.replaceRange(target.start, target.end, expected), editor.text.toString())
                        assertEquals(editor.length(), editor.selectionStart)
                        assertTrue(SemanticEdit.undo(ic, change!!))
                        assertEquals(sentence, editor.text.toString())
                    }
                }
            }
            assertTrue(failures.joinToString("; "), failures.isEmpty())
        } finally { model.close() }
    }
}
