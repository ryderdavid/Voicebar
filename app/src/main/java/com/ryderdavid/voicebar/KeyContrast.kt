package com.ryderdavid.voicebar

import android.graphics.Color
import androidx.core.graphics.ColorUtils

/** Keyboard-only contrast against the actual app-colored surface, including palette transitions. */
internal object KeyContrast {
    data class Colors(val fill: Int, val ink: Int, val hint: Int)

    fun inkFor(ink: Int, background: Int): Int =
        opaque(ink).takeIf { contrast(it, opaque(background)) >= TEXT_CONTRAST } ?: strongest(opaque(background))

    fun resolve(fill: Int, ink: Int, surface: Int): Colors {
        val background = opaque(surface)
        val proposed = opaque(fill)
        // Move perceptual lightness, retaining the approved hue and chroma instead of
        // mixing with black/white. A modest fill separation preserves the soft palette.
        val lab = Palette.Lab.of(proposed)
        val endLightness = if (Palette.Lab.of(background).l >= 50.0) 0.0 else 100.0
        val key = if (contrast(proposed, background) >= FILL_CONTRAST) proposed else
            run {
                var lo = 0.0; var hi = 1.0
                var result = Palette.Lab.color(endLightness, lab.c, lab.h)
                repeat(12) {
                    val mid = (lo + hi) / 2.0
                    val candidate = Palette.Lab.color(lab.l + (endLightness - lab.l) * mid, lab.c, lab.h)
                    if (contrast(candidate, background) >= FILL_CONTRAST) { hi = mid; result = candidate }
                    else lo = mid
                }
                result
            }
        val foreground = inkFor(ink, key)
        // Hints used to be 45%-opaque text, which became barely visible on pale keys.
        val hint = toward(key, foreground) { contrast(it, key) >= TEXT_CONTRAST }
        return Colors(key, foreground, hint)
    }

    private fun opaque(c: Int) = c or 0xFF000000.toInt()
    private fun contrast(a: Int, b: Int) = ColorUtils.calculateContrast(a, b)
    private fun strongest(background: Int): Int =
        if (contrast(Color.BLACK, background) >= contrast(Color.WHITE, background)) Color.BLACK else Color.WHITE

    /** Smallest tint adjustment meeting the condition; always retain a passing endpoint. */
    private inline fun toward(from: Int, to: Int, enough: (Int) -> Boolean): Int {
        if (enough(from)) return from
        var lo = 0f; var hi = 1f
        var result = to
        repeat(12) {
            val mid = (lo + hi) / 2f
            val candidate = ColorUtils.blendARGB(from, to, mid)
            if (enough(candidate)) { hi = mid; result = candidate } else lo = mid
        }
        return result
    }

    private const val FILL_CONTRAST = 1.2
    private const val TEXT_CONTRAST = 4.5
}
