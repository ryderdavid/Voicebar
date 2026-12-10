package com.ryderdavid.voicebar

/**
 * voicebar-h1rk: the docked bar's row as the user laid it out: which buttons, in what order, how
 * wide each. Menu, Cursor, ABC and Voice are always there; the three own keys can be left off.
 * Saved as "menu:1,key_a:1,cursor:1,abc:1,voice:1.6,key_b:1,key_c:1" ([Prefs.BAR_LAYOUT]).
 */
object BarLayout {
    enum class Slot(val pref: String, val required: Boolean, val id: String) {
        MENU("menu", true, "more"), KEY_A("key_a", false, "space"), CURSOR("cursor", true, "cursor"),
        ABC("abc", true, "abc"), VOICE("voice", true, "voice"), KEY_B("key_b", false, "bksp"), KEY_C("key_c", false, "enter");
        companion object { fun of(pref: String) = entries.firstOrNull { it.pref == pref } }
    }

    data class Entry(val slot: Slot, val weight: Float)

    /** The widths offered in settings: slim, regular, wide, widest. */
    val WIDTHS = listOf(0.7f, 1f, 1.6f, 2.4f)
    const val MIN_WEIGHT = 0.5f
    const val MAX_WEIGHT = 3f

    val DEFAULT = listOf(
        Entry(Slot.MENU, 1f), Entry(Slot.KEY_A, 1f), Entry(Slot.CURSOR, 1f), Entry(Slot.ABC, 1f),
        Entry(Slot.VOICE, 1.6f), Entry(Slot.KEY_B, 1f), Entry(Slot.KEY_C, 1f),
    )

    fun isDefault(layout: List<Entry>) = layout == DEFAULT

    /** The saved row: unknown names dropped, repeats ignored, a missing required button put back at the end. */
    fun parse(saved: String?): List<Entry> {
        if (saved.isNullOrBlank()) return DEFAULT
        val out = ArrayList<Entry>()
        for (part in saved.split(',')) {
            val bits = part.trim().split(':')
            val slot = Slot.of(bits[0].trim()) ?: continue
            if (out.any { it.slot == slot }) continue
            val w = bits.getOrNull(1)?.trim()?.toFloatOrNull()?.takeIf { it.isFinite() } ?: 1f
            out += Entry(slot, w.coerceIn(MIN_WEIGHT, MAX_WEIGHT))
        }
        for (d in DEFAULT) if (d.slot.required && out.none { it.slot == d.slot }) out += d
        return out
    }

    fun save(layout: List<Entry>) = layout.joinToString(",") { "${it.slot.pref}:${trim(it.weight)}" }

    private fun trim(w: Float) = if (w == w.toInt().toFloat()) w.toInt().toString() else w.toString()

    /** Each button's left edge and width across [width], [gap] between them. */
    fun spans(layout: List<Entry>, left: Float, width: Float, gap: Float): List<Triple<Slot, Float, Float>> {
        val total = layout.sumOf { it.weight.toDouble() }.toFloat()
        val unit = (width - (layout.size - 1) * gap) / total
        var x = left
        return layout.map { e -> Triple(e.slot, x, unit * e.weight).also { x += unit * e.weight + gap } }
    }

    fun move(layout: List<Entry>, from: Int, to: Int) = layout.toMutableList().apply { add(to, removeAt(from)) }
    fun resize(layout: List<Entry>, slot: Slot, weight: Float) = layout.map { if (it.slot == slot) it.copy(weight = weight) else it }
    fun remove(layout: List<Entry>, slot: Slot) = if (slot.required) layout else layout.filter { it.slot != slot }
    fun add(layout: List<Entry>, slot: Slot) = if (layout.any { it.slot == slot }) layout else layout + Entry(slot, 1f)
}
