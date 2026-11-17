package com.ryderdavid.voicebar

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ryderdavid.voicebar.voice.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CloudSentenceOnDeviceTest {
    @Test fun liveSentenceCorpus() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        assumeTrue(context.packageName.endsWith(".semanticprobe"))
        val args = InstrumentationRegistry.getArguments()
        val model = args.getString("model") ?: OpenAICleanupRequest.LUNA
        val keyName = CleanupModels.keyName(model)
        val staged = java.io.File(context.noBackupFilesDir, "semantic-test-key")
        if (staged.exists()) {
            val value = staged.readText().trim()
            staged.delete()
            check(Secrets.put(context, keyName, value)) { "Could not securely store the probe credential" }
        }
        check(Secrets.has(context, keyName)) { "Stage the probe credential through secure stdin first" }
        Prefs.get(context).edit().putBoolean(Prefs.CLOUD_TYPING, true).putString(Prefs.CLEANUP_MODEL, model).commit()
        val checker = CloudTypingSentenceModel(choice = { CleanupModels.Choice(model, CleanupModels.provider(model), Secrets.get(context, keyName)!!) })
        val only = args.getString("cases")?.split(',')?.toSet()
        val failures = mutableListOf<String>()
        for (row in context.assets.open("semantic_typing.tsv").bufferedReader().use { it.readLines() }) {
            val (label, raw, wanted) = row.split('\t')
            if (only != null && label !in only) continue
            val original = raw.replace("\\n", "\n")
            val expected = wanted.replace("\\n", "\n")
            val started = android.os.SystemClock.uptimeMillis()
            val reply = checker.check(context, original, emptyList()) { true }
            val actual = reply.text?.let { TypingCleanup.parse(original, it)?.after } ?: original
            android.util.Log.i("CloudSentenceCorpus", "$label\t${if (actual == expected) "PASS" else "FAIL"}\t${android.os.SystemClock.uptimeMillis() - started}\t$actual\t${reply.text ?: "unavailable"}")
            if (actual != expected) failures += "$label: expected <$expected> got <$actual>"
            if (!reply.completed) { failures += "provider unavailable"; break }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }
}
