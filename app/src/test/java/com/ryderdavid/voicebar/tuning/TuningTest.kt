package com.ryderdavid.voicebar.tuning

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TuningTest {
    @get:Rule val tmp = TemporaryFolder()

    @After fun reset() { Tuning.apply(emptyMap()) }

    @Test fun everySettingInTheFileHasAHandleAndTheBuiltInValue() {
        val handles = T::class.java.declaredFields.filter { it.name != "INSTANCE" && !it.name.startsWith("$") }.map { it.get(null) }
        val ids = handles.map { when (it) { is Tuning.Num -> it.id; is Tuning.Whole -> it.id; is Tuning.Text -> it.id; else -> error("$it") } }
        assertEquals(Tuning.specs.map { it.id }.sorted(), ids.sorted())
        for (h in handles) when (h) {
            is Tuning.Num -> assertEquals(h.id, Tuning.spec(h.id)!!.default as Float, h.v, 0f)
            is Tuning.Whole -> assertEquals(h.id, Tuning.spec(h.id)!!.default, h.v)
            is Tuning.Text -> assertEquals(h.id, Tuning.spec(h.id)!!.default, h.v)
        }
    }

    @Test fun everySettingIsDescribedAndInsideItsLimits() {
        val areas = Tuning.areas.map { it.id }.toSet()
        for (s in Tuning.specs) {
            assertTrue(s.id, s.area in areas && s.label.isNotBlank() && s.help.length > 20)
            if (s.kind != Tuning.Kind.TEXT) assertTrue(s.id, (s.default as Number).toFloat() in s.min..s.max)
        }
    }

    @Test fun aProfileChangesWhatTheCodeReadsAndIsHeldToTheLimits() {
        val kept = Tuning.apply(mapOf("autocorrect.margin" to 99, "space.double_space_ms" to 300.4, "nonsense" to 1,
            "autocorrect.swap_cost" to "text", "cleanup.extra_instructions" to "Keep it casual.", "tap.core" to 0.35))
        assertEquals(4f, T.autocorrectMargin.v, 0f)
        assertEquals(300, T.spaceDoubleSpaceMs.v)
        assertEquals("Keep it casual.", T.cleanupExtraInstructions.v)
        assertEquals(setOf("autocorrect.margin", "space.double_space_ms", "cleanup.extra_instructions"), kept.keys)
        assertEquals(4f, com.ryderdavid.voicebar.voice.WordSuggester.MARGIN, 0f)
        Tuning.apply(emptyMap())
        assertEquals(1f, T.autocorrectMargin.v, 0f)
        assertEquals("", T.cleanupExtraInstructions.v)
    }

    @Test fun listenersHearOnlyRealChangesAndWhetherToRebuild() {
        val heard = ArrayList<Boolean>()
        val l = Tuning.Listener { heard += it }
        Tuning.addListener(l)
        Tuning.apply(mapOf("autocorrect.margin" to 1.5))
        Tuning.apply(mapOf("autocorrect.margin" to 1.5))
        Tuning.apply(mapOf("autocorrect.margin" to 1.5, "autocorrect.known_freq" to 60))
        Tuning.removeListener(l)
        assertEquals(listOf(false, true), heard)
    }

    @Test fun acceptedChangesBecomeNumberedProfilesThatCanBeSwitched() {
        val store = TuningStore(tmp.newFolder())
        assertEquals(TuningStore.BUILT_IN, store.activeId())
        val a = store.adopt("Calmer autocorrect", "Changes fewer words by itself.", mapOf("autocorrect.margin" to 1.6),
            mapOf("autocorrect.margin" to "Needs to be surer before changing a word."), "it keeps changing my words", now = 1000)!!
        assertEquals("v1", a.id)
        assertEquals(1.6f, T.autocorrectMargin.v, 1e-6f)
        val b = store.adopt("Fewer double-space periods", "", mapOf("space.double_space_ms" to 250), emptyMap(), "", now = 2000)!!
        assertEquals("v2", b.id); assertEquals("v1", b.parent)
        assertEquals(setOf("autocorrect.margin", "space.double_space_ms"), b.values.keys)
        assertEquals(listOf("space.double_space_ms"), b.changes.map { it.id })
        assertEquals(450, b.changes[0].from); assertEquals(250, b.changes[0].to)
        // nothing new: no profile
        assertNull(store.adopt("Same", "", mapOf("space.double_space_ms" to 250), emptyMap(), ""))
        assertEquals(listOf("v2", "v1"), store.list().map { it.id })

        assertTrue(store.activate("v1"))
        assertEquals(450, T.spaceDoubleSpaceMs.v); assertEquals(1.6f, T.autocorrectMargin.v, 1e-6f)
        assertTrue(store.activate(TuningStore.BUILT_IN))
        assertEquals(1f, T.autocorrectMargin.v, 0f)
        assertFalse(store.activate("v9"))

        // a fresh store on the same folder (the app restarted) finds the same state
        store.activate("v2")
        val again = TuningStore(store.let { tmp.root.listFiles()!!.first() })
        assertEquals("v2", again.activeId())
        assertEquals(b.values, again.activeValues())
        assertEquals("Needs to be surer before changing a word.", again.get("v1")!!.changes[0].note)

        // undoing a change back to the built-in value drops it from the profile
        val c = store.adopt("Back to normal periods", "", mapOf("space.double_space_ms" to 450), emptyMap(), "", now = 3000)!!
        assertEquals(setOf("autocorrect.margin"), c.values.keys)
        store.delete("v3")
        assertEquals(TuningStore.BUILT_IN, store.activeId())
        assertEquals(1f, T.autocorrectMargin.v, 0f)
    }

    @Test fun aSharedProfileImportsUnderANewNumberWithoutBeingUsed() {
        val theirs = TuningStore(tmp.newFolder())
        val p = theirs.adopt("Thumbs low", "Reads low taps as letters.", mapOf("tap.aim_y" to 0.1, "bogus" to 3), mapOf("tap.aim_y" to "You hit low."), "")!!
        Tuning.apply(emptyMap())
        val mine = TuningStore(tmp.newFolder())
        val got = mine.import(p.toJson().toString())
        assertNotNull(got)
        assertEquals("v1", got!!.id); assertEquals("Thumbs low", got.name)
        assertEquals(mapOf<String, Any>("tap.aim_y" to 0.1f), got.values)
        assertEquals(TuningStore.BUILT_IN, mine.activeId())
        assertEquals(0f, T.tapAimY.v, 0f)
        assertNull(mine.import("{\"format\":\"something else\"}"))
        assertNull(mine.import("not json"))
    }
}
