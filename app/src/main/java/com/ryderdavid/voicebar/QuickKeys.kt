package com.ryderdavid.voicebar

import android.content.SharedPreferences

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
    }
}
