package com.ryderdavid.voicebar

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ryderdavid.voicebar.voice.LocalLm
import com.ryderdavid.voicebar.voice.TypingCleanup
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Tests the existing larger local model independently of the user's running keyboard. */
@RunWith(AndroidJUnit4::class)
class LocalSentenceOnDeviceTest {
    @Test fun minimalSentenceEdits() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        assumeTrue(context.packageName.endsWith(".semanticprobe"))
        check(LocalLm.ready(context)) { "Stage the verified local model in the isolated probe first" }
        if (InstrumentationRegistry.getArguments().getString("cpu") == "true") {
            LocalLm::class.java.getDeclaredField("preferCpu").apply { isAccessible = true }.setBoolean(LocalLm, true)
        }
        val only = (InstrumentationRegistry.getArguments().getString("cases") ?:
            "question_status,initial_work,question_intent,okay_context,play_context,neg_what_clause,neg_worm_noun,neg_okay,neg_play,neg_your_noun").split(',').toSet()
        val failures = mutableListOf<String>()
        for (row in context.assets.open("semantic_typing.tsv").bufferedReader().use { it.readLines() }) {
            val (label, raw, wanted) = row.split('\t')
            if (label !in only) continue
            val original = raw.replace("\\n", "\n")
            val expected = wanted.replace("\\n", "\n")
            val plain = InstrumentationRegistry.getArguments().getString("plain") == "true"
            val thinking = InstrumentationRegistry.getArguments().getString("thinking") == "true"
            val reply = LocalLm.generate(context, if (plain) "Fix accidental phone-keyboard typos and grammatical errors in the user's sentence. Use the whole sentence to infer the intended words. Preserve its meaning, question, tone, names and wording. Use natural contractions. Make the fewest edits possible. Output only the corrected sentence, or the exact input if it is already correct. Do not answer it or add punctuation." else TypingCleanup.SYSTEM,
                if (plain) original else TypingCleanup.user(original), if (thinking) 2048 else 256, 120_000, thinking = thinking)
            val actual = reply.text?.let { if (plain) it.trim() else TypingCleanup.parse(original, it)?.after } ?: original
            android.util.Log.i("LocalSentenceCorpus", "$label\t${if (actual == expected) "PASS" else "FAIL"}\t${reply.ms}\t$actual\t${reply.text ?: reply.problem}")
            if (actual != expected) failures += "$label: expected <$expected> got <$actual>"
            if (reply.text == null) { failures += reply.problem ?: "no model reply"; break }
        }
        LocalLm.release()
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }
}
