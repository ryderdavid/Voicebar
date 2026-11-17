package com.ryderdavid.voicebar

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ryderdavid.voicebar.voice.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Whole sentences, including every eligible correct word, through the actual native model. */
@RunWith(AndroidJUnit4::class)
class SemanticCorpusOnDeviceTest {
    @Test fun sentenceCorpus() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        assumeTrue(context.packageName.endsWith(".semanticprobe"))
        val lines = context.assets.open("words_en.txt").bufferedReader().use { it.readLines() }
        val dictionary = WordSuggester(lines.map { it.substringBefore('\t') },
            freqs = IntArray(lines.size) { lines[it].substringAfter('\t', "1").toIntOrNull() ?: 1 },
            spelling = context.assets.open("spelling_en.txt").bufferedReader().use { it.readLines() })
        val args = InstrumentationRegistry.getArguments()
        val mode = args.getString("model") ?: "smol"
        val primary: WordLm = if (mode == "futo") FutoContextLm.load(context) else SmolLm.load(context)
        val secondary: WordLm? = if (mode == "ensemble") FutoContextLm.load(context) else null
        val model = object : WordLm {
            override val name = mode
            override fun close() { primary.close(); secondary?.close() }
            override fun predict(before: String, n: Int) = primary.predict(before, n)
            override fun score(before: String, candidates: List<String>): FloatArray? {
                val a = primary.score(before, candidates)
                val b = secondary?.score(before, candidates)
                if (a == null) return b
                if (b == null) return a
                return FloatArray(a.size) { (a[it] + b[it]) / 2f }
            }
        }
        val failures = mutableListOf<String>()
        val cases = context.assets.open("semantic_typing.tsv").bufferedReader().use { it.readLines() }
        val only = args.getString("cases")?.split(',')?.toSet()
        try {
            for (row in cases) {
                val (label, raw, wanted) = row.split('\t')
                if (only != null && label !in only) continue
                val original = raw.replace("\\n", "\n")
                val expected = wanted.replace("\\n", "\n")
                var actual = original
                val touched = mutableSetOf<String>()
                val t0 = android.os.SystemClock.uptimeMillis()
                for (pass in 0 until 4) {
                    val proposal = ContextTypingCheck.targets(actual, dictionary::known)
                        .asSequence().filter { it.key !in touched && !dictionary.explicitlyKept(it.word) }
                        .mapNotNull { target ->
                            val candidates = dictionary.contextCandidates(target.word, model.predict(target.left, 6).orEmpty().map { it.first })
                            val scorer = object : WordLm {
                                override val name = model.name
                                override fun close() {}
                                override fun score(before: String, candidates: List<String>): FloatArray? {
                                    val scores = if (args.getString("neutralInitial") == "true" && target.sentenceInitial && before == target.left)
                                        FloatArray(candidates.size) else model.score(before, candidates)
                                    if (args.getString("detail") == "true") android.util.Log.i("SemanticCorpusScore", "$label :: $before :: ${candidates.zip(scores?.toList().orEmpty())}")
                                    return scores
                                }
                            }
                            ContextTypingCheck.choose(target, candidates, scorer) { true }
                        }.firstOrNull() ?: break
                    touched += proposal.target.key
                    actual = actual.replaceRange(proposal.target.start, proposal.target.end, proposal.replacement)
                    touched += proposal.target.left.takeLast(64) + "|" + proposal.replacement.lowercase()
                }
                val elapsed = android.os.SystemClock.uptimeMillis() - t0
                android.util.Log.i("SemanticCorpus", "$label\t${if (actual == expected) "PASS" else "FAIL"}\t$elapsed\t${actual.replace("\n", "\\n")}")
                if (actual != expected) failures += "$label: expected <$expected> got <$actual>"
            }
        } finally { model.close() }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }
}
