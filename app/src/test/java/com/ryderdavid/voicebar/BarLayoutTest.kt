package com.ryderdavid.voicebar

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** voicebar-h1rk: the docked bar's row as laid out in settings. */
class BarLayoutTest {
    @Test fun `nothing saved is the usual seven`() {
        assertEquals(BarLayout.DEFAULT, BarLayout.parse(null))
        assertEquals(BarLayout.DEFAULT, BarLayout.parse(""))
        assertTrue(BarLayout.isDefault(BarLayout.parse(BarLayout.save(BarLayout.DEFAULT))))
    }

    @Test fun `a saved row comes back as it was`() {
        val row = listOf(
            BarLayout.Entry(BarLayout.Slot.VOICE, 2.4f), BarLayout.Entry(BarLayout.Slot.ABC, 1f),
            BarLayout.Entry(BarLayout.Slot.CURSOR, 0.7f), BarLayout.Entry(BarLayout.Slot.MENU, 1f), BarLayout.Entry(BarLayout.Slot.KEY_C, 1.6f),
        )
        assertEquals(row, BarLayout.parse(BarLayout.save(row)))
    }

    @Test fun `junk is dropped and the buttons the bar needs come back`() {
        val row = BarLayout.parse("voice:9,nonsense:1,voice:1,key_a:abc,,cursor:-4")
        assertEquals(listOf(BarLayout.Slot.VOICE, BarLayout.Slot.KEY_A, BarLayout.Slot.CURSOR, BarLayout.Slot.MENU, BarLayout.Slot.ABC), row.map { it.slot })
        assertEquals(BarLayout.MAX_WEIGHT, row[0].weight)
        assertEquals(1f, row[1].weight)
        assertEquals(BarLayout.MIN_WEIGHT, row[2].weight)
    }

    @Test fun `the buttons fill the width in proportion`() {
        val row = listOf(BarLayout.Entry(BarLayout.Slot.MENU, 1f), BarLayout.Entry(BarLayout.Slot.VOICE, 2f), BarLayout.Entry(BarLayout.Slot.ABC, 1f))
        val spans = BarLayout.spans(row, 10f, 420f, 10f)
        assertEquals(listOf(10f, 120f, 330f), spans.map { it.second })
        assertEquals(listOf(100f, 200f, 100f), spans.map { it.third })
    }

    @Test fun `an own key comes off and goes back on, a needed one stays`() {
        val without = BarLayout.remove(BarLayout.DEFAULT, BarLayout.Slot.KEY_A)
        assertEquals(6, without.size)
        assertEquals(BarLayout.DEFAULT, BarLayout.remove(BarLayout.DEFAULT, BarLayout.Slot.VOICE))
        assertEquals(BarLayout.Slot.KEY_A, BarLayout.add(without, BarLayout.Slot.KEY_A).last().slot)
        assertEquals(BarLayout.Slot.VOICE, BarLayout.move(BarLayout.DEFAULT, 4, 0).first().slot)
        assertEquals(2.4f, BarLayout.resize(BarLayout.DEFAULT, BarLayout.Slot.VOICE, 2.4f)[4].weight)
    }
}
