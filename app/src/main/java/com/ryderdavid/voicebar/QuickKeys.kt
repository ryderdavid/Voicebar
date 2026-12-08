package com.ryderdavid.voicebar

import android.content.SharedPreferences
import android.graphics.Canvas
import android.graphics.Paint

/**
 * voicebar-55y: a key of the shortcut row, the thin row of glyphs on the docked voice bar. [pref] is
 * how it's saved; [label] names it in settings.
 */
enum class QuickKey(val pref: String, val glyph: Icons.Glyph, val label: Int) {
    SELECT_ALL("select_all", Icons.Glyph.SELECT_ALL, R.string.quick_select_all),
    CUT("cut", Icons.Glyph.CUT, R.string.quick_cut),
    COPY("copy", Icons.Glyph.COPY, R.string.quick_copy),
    PASTE("paste", Icons.Glyph.PASTE, R.string.quick_paste),
    UNDO("undo", Icons.Glyph.UNDO, R.string.quick_undo),
    FILTER("filter", Icons.Glyph.GRAPHIC_EQ, R.string.quick_filter),
    LAST_DICTATION("last_dictation", Icons.Glyph.HISTORY, R.string.quick_last),
    FIX_LAST("fix_last", Icons.Glyph.EDIT, R.string.quick_fix_last),
    CLEAN("clean", Icons.Glyph.AUTO_FIX, R.string.quick_clean);

    companion object {
        /** As many as fit beside ⋯ on the cover screen. */
        const val MAX = 6
        val DEFAULT = listOf(SELECT_ALL, CUT, COPY, PASTE, UNDO, FILTER)

        fun parse(saved: String?): List<QuickKey> =
            if (saved == null) DEFAULT
            else saved.split(',').mapNotNull { p -> entries.firstOrNull { it.pref == p.trim() } }.distinct().take(MAX)

        fun save(keys: List<QuickKey>) = keys.distinct().take(MAX).joinToString(",") { it.pref }

        /** The row's keys as the settings have them: none when the row is off. */
        fun of(prefs: SharedPreferences): List<QuickKey> =
            if (!prefs.getBoolean(Prefs.QUICK_ROW, Prefs.DEFAULT_QUICK_ROW)) emptyList()
            else parse(prefs.getString(Prefs.QUICK_KEYS, null))

        /** The row's keys in the order the bar lays them out: the edit keys, then the voice filter. */
        fun rowOrder(keys: List<QuickKey>): List<QuickKey> = keys.filter { it != FILTER } + keys.filter { it == FILTER }

        /**
         * voicebar-vnp1: the keys an empty field's strip shows on the tap keyboard, in the bar's
         * order. The keys chosen in settings, even while the row itself is hidden from the bar.
         */
        fun forStrip(prefs: SharedPreferences): List<QuickKey> = rowOrder(parse(prefs.getString(Prefs.QUICK_KEYS, null)))

        /** The key a strip choice of the shortcut row stands for (its text is the key's [pref]). */
        fun of(pref: String): QuickKey? = entries.firstOrNull { it.pref == pref }

        /**
         * A key's glyph at ([cx], [cy]) in [fill]'s colour: the filter struck through when it's off
         * ([lit] false), Select all with a small copy sign when a tap also copies ([selection] false).
         */
        fun draw(canvas: Canvas, key: QuickKey, cx: Float, cy: Float, size: Float, d: Float, fill: Paint, stroke: Paint, lit: Boolean, selection: Boolean) {
            when (key) {
                FILTER -> {
                    Icons.draw(canvas, Icons.Glyph.GRAPHIC_EQ, cx, cy, size, fill)
                    if (!lit) {
                        stroke.color = fill.color; stroke.strokeWidth = 1.8f * d
                        canvas.drawLine(cx - 8 * d, cy + 8 * d, cx + 8 * d, cy - 8 * d, stroke)
                    }
                }
                SELECT_ALL -> {
                    Icons.draw(canvas, Icons.Glyph.SELECT_ALL, cx, cy, size, fill)
                    if (!selection) Icons.draw(canvas, Icons.Glyph.COPY, cx + 8 * d, cy + 7 * d, size * 11f / 20f, fill)
                }
                else -> Icons.draw(canvas, key.glyph, cx, cy, size, fill)
            }
        }
    }
}
