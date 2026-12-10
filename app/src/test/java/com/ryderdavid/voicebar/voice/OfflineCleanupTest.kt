package com.ryderdavid.voicebar.voice

import com.ryderdavid.voicebar.Prefs
import com.ryderdavid.voicebar.voice.OfflineCleanup.Plan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OfflineCleanupTest {
    private fun plan(mode: String = Prefs.LOCAL_CLEANUP_FALLBACK, ready: Boolean = true, key: Boolean = true, online: Boolean = true) =
        OfflineCleanup.plan(mode, ready, key, online)

    @Test fun withoutGemmaDownloadedNothingChanges() {
        assertEquals(Plan.ONLINE, plan(ready = false))
        assertEquals(Plan.ONLINE, plan(ready = false, online = false))
        assertEquals(Plan.NONE, plan(ready = false, key = false))
        assertEquals(Plan.ONLINE, plan(mode = Prefs.LOCAL_CLEANUP_ALWAYS, ready = false))
    }

    @Test fun byDefaultGemmaStepsInWhenTheOnlineModelCantBeUsed() {
        assertEquals(Plan.ONLINE_THEN_LOCAL, plan())
        assertEquals(Plan.LOCAL, plan(online = false))
        assertEquals(Plan.LOCAL, plan(key = false))
        assertEquals(Plan.LOCAL, plan(key = false, online = false))
    }

    @Test fun alwaysMeansThePhoneEvenWithAKeyAndAConnection() {
        assertEquals(Plan.LOCAL, plan(mode = Prefs.LOCAL_CLEANUP_ALWAYS))
    }

    @Test fun neverKeepsTheDownloadButIgnoresIt() {
        assertEquals(Plan.ONLINE, plan(mode = Prefs.LOCAL_CLEANUP_OFF, online = false))
        assertEquals(Plan.NONE, plan(mode = Prefs.LOCAL_CLEANUP_OFF, key = false))
    }

    @Test fun roomForTheReplyGrowsWithWhatWasSaidUpToALimit() {
        assertEquals(96, LocalCleaner.maxOutput("", ""))
        assertTrue(LocalCleaner.maxOutput("", "a".repeat(300)) >= 150)
        assertEquals(1024, LocalCleaner.maxOutput("", "a".repeat(100_000)))
    }

    private class Fake(override val service: String, private val out: String?, override val problem: String? = null) : Cleaner {
        var calls = 0
        override fun clean(raw: String): String? { calls++; return out }
    }

    @Test fun theOnlineModelIsTriedFirstAndGemmaOnlyWhenItGivesNothing() {
        val claude = Fake("Claude", "Cleaned by Claude.")
        val gemma = Fake("Gemma", "Cleaned by Gemma.")
        val f = FallbackCleaner(claude, gemma)
        assertEquals("Cleaned by Claude.", f.clean("raw"))
        assertEquals(0, gemma.calls)
        assertEquals("Claude", f.service)

        val down = Fake("Claude", null, problem = "no connection")
        val f2 = FallbackCleaner(down, gemma)
        assertEquals("Cleaned by Gemma.", f2.clean("raw"))
        assertEquals(1, gemma.calls)
        assertEquals("Gemma", f2.service)
        assertNull(f2.problem)
    }

    @Test fun fallingBackOnAFinishedDictationIsSaidOnceWithWhoAndWhy() {
        val told = ArrayList<String>()
        val gemma = Fake("Gemma", "Cleaned by Gemma.")
        val f = FallbackCleaner(Fake("Claude", null, problem = "no connection"), gemma) { service, why -> told += "$service: $why" }
        assertEquals("Cleaned by Gemma.", f.cleanAtPause("", "raw"))
        assertEquals(emptyList(), told, "a pause mid-dictation falls back quietly")
        assertEquals("Cleaned by Gemma.", f.clean("raw"))
        assertEquals(listOf("Claude: no connection"), told)
        val fine = FallbackCleaner(Fake("Claude", "ok"), gemma) { _, _ -> told += "again" }
        fine.clean("raw")
        assertEquals(1, told.size, "nothing is said when the online model answers")
    }

    @Test fun whenBothFailTheProblemIsGemmas() {
        val f = FallbackCleaner(Fake("Claude", null, "no connection"), Fake("Gemma", null, "Gemma took too long"))
        assertNull(f.clean("raw"))
        assertEquals("Gemma took too long", f.problem)
    }
}
