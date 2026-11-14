package com.ryderdavid.voicebar

import androidx.core.graphics.ColorUtils
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class PaletteTest {
    private val theme = Palette(ApplicationProvider.getApplicationContext())

    private fun contrast(a: Int, b: Int) = ColorUtils.calculateContrast(a or 0xFF000000.toInt(), b or 0xFF000000.toInt())
    private fun lightness(c: Int) = DoubleArray(3).also { ColorUtils.colorToLAB(c, it) }[0]

    private fun readable(p: Palette) {
        assertTrue(contrast(p.onBloomKey, p.bloomKey) >= 4.5, "letters on keys")
        assertTrue(contrast(p.onPressed, p.pressed) >= 4.5, "↵'s icon")
        assertTrue(contrast(p.onDiagonal, p.diagonal) >= 4.5, "function keys")
        assertTrue(contrast(p.onCardinal, p.cardinal) >= 4.5, "the menu's text")
        assertTrue(contrast(p.onCenter, p.center) >= 4.5, "notes")
    }

    @Test fun aLightAppGivesALightKeyboardInItsColor() {
        val seed = 0xFFE2ECE4.toInt() // a pale green chat app
        val p = Palette.seeded(seed, theme)
        assertEquals(seed, p.disc, "the bar's surface is the app's color")
        assertFalse(p.dark)
        readable(p)
        assertTrue(lightness(p.bloomKey) > lightness(p.disc), "the keys stand out lighter than the surface")
        assertTrue(lightness(p.cardinal) < lightness(p.disc), "the keyboard's card a step deeper")
        // the strong color keeps the app's green
        val lab = DoubleArray(3).also { ColorUtils.colorToLAB(p.pressed, it) }
        assertTrue(lab[1] < -5, "green, not the theme's blue")
    }

    @Test fun aDarkAppGivesADarkKeyboard() {
        val p = Palette.seeded(0xFF27222E.toInt(), theme)
        assertTrue(p.dark)
        readable(p)
        assertTrue(lightness(p.bloomKey) > lightness(p.disc))
    }

    @Test fun aGrayAppTakesItsAccentsFromTheTheme() {
        val p = Palette.seeded(0xFFFFFFFF.toInt(), theme)
        readable(p)
        val hue = { c: Int -> DoubleArray(3).also { ColorUtils.colorToLAB(c, it) }.let { Math.atan2(it[2], it[1]) } }
        assertTrue(kotlin.math.abs(hue(p.pressed) - hue(theme.pressed)) < 0.35, "↵ keeps the theme's hue")
    }

    @Test fun mixingIsAFadeBetweenTheTwo() {
        val a = Palette.seeded(0xFFE2ECE4.toInt(), theme)
        val b = Palette.seeded(0xFF27222E.toInt(), theme)
        assertEquals(a.disc, a.mix(b, 0f).disc)
        assertEquals(b.disc, a.mix(b, 1f).disc)
        assertEquals(ColorUtils.blendARGB(a.disc, b.disc, 0.5f), a.mix(b, 0.5f).disc)
    }
}
