package com.ryderdavid.voicebar

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AppLogTest {
    @Test fun keepsOnlyTheLastFiveMinutes() {
        AppLog.clear()
        AppLog.log("dictation", "old one")
        val later = System.currentTimeMillis() + AppLog.KEEP_MS + 1000
        AppLog.log("dictation", "new one")
        val text = AppLog.text(later)
        assertFalse(text.contains("old one"))
        AppLog.clear()
        AppLog.log("send", "pressed the app's Send")
        assertTrue(AppLog.text().contains("send: pressed the app's Send"))
        assertTrue(AppLog.excerpt("hello there", 5).startsWith("\"hello…\""))
    }
}

/** voicebar-m2q: lines are saved too, so they outlast the five minutes. */
class AppLogSavedTest {
    @Test fun linesAreSavedAndReadBackOldestFirst() {
        val dir = kotlin.io.path.createTempDirectory("applog").toFile()
        AppLog.attach(dir)
        AppLog.clear()
        AppLog.log("cleanup", "first")
        AppLog.log("cleanup", "second")
        val saved = AppLog.saved()
        assertTrue(saved.indexOf("cleanup: first") in 0 until saved.indexOf("cleanup: second"), saved)
        assertTrue(AppLog.report("h", all = true).contains("== Voicebar events (saved) =="))
        AppLog.clear()
        assertFalse(AppLog.saved().contains("first"))
        dir.deleteRecursively()
    }
}
