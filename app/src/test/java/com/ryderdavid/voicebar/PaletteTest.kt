package com.ryderdavid.voicebar

import androidx.core.graphics.ColorUtils
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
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

    @Test fun anAppThatBlocksScreenshotsKeepsTheThemesSurfaceWithItsIconsAccent() {
        val green = 0xFF1B8E3A.toInt() // a banking app's icon
        val p = Palette.accented(green, theme)
        assertEquals(theme.disc or 0xFF000000.toInt(), p.disc, "the surface stays the theme's")
        assertEquals(theme.dark, p.dark)
        readable(p)
        val lab = DoubleArray(3).also { ColorUtils.colorToLAB(p.pressed, it) }
        assertTrue(lab[1] < -5, "the strong color is the icon's green, not the theme's blue")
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

    private fun nightTheme(): Palette {
        RuntimeEnvironment.setQualifiers("+night")
        return Palette(ApplicationProvider.getApplicationContext())
    }

    @Test fun aDarkAppInDarkModeGivesADarkKeyboardInItsColor() {
        val dark = nightTheme()
        assertTrue(dark.dark)
        val seed = 0xFF27222E.toInt()
        val p = Palette.seeded(seed, dark)
        assertEquals(seed, p.disc)
        assertTrue(p.dark)
        readable(p)
        assertTrue(lightness(p.bloomKey) > lightness(p.disc))
    }

    @Test fun aWhiteAppInDarkModeStillGivesADarkKeyboard() {
        val p = Palette.seeded(0xFFFFFFFF.toInt(), nightTheme())
        assertTrue(p.dark, "the system's mode, not the app's")
        assertTrue(lightness(p.disc) < 20, "a dark surface")
        assertTrue(lightness(p.bloomKey) < 50, "dark keys")
        readable(p)
    }

    @Test fun aDarkAppInLightModeStillGivesALightKeyboardWithItsHue() {
        assertFalse(theme.dark)
        val seed = 0xFF103A20.toInt() // a deep green app
        val p = Palette.seeded(seed, theme)
        assertFalse(p.dark, "the system's mode, not the app's")
        assertTrue(lightness(p.disc) > 85, "a light surface")
        val lab = DoubleArray(3).also { ColorUtils.colorToLAB(p.disc, it) }
        assertTrue(lab[1] < -2, "tinted with the app's green")
        readable(p)
    }

    @Test fun aGrayAppTakesItsAccentsFromTheTheme() {
        val p = Palette.seeded(0xFFFFFFFF.toInt(), theme)
        readable(p)
        val hue = { c: Int -> DoubleArray(3).also { ColorUtils.colorToLAB(c, it) }.let { Math.atan2(it[2], it[1]) } }
        assertTrue(kotlin.math.abs(hue(p.pressed) - hue(theme.pressed)) < 0.35, "↵ keeps the theme's hue")
    }

    @Test fun mixingIsAFadeBetweenTheTwo() {
        val a = Palette.seeded(0xFFE2ECE4.toInt(), theme)
        val b = Palette.seeded(0xFFC8D8F0.toInt(), theme)
        assertEquals(a.disc, a.mix(b, 0f).disc)
        assertEquals(b.disc, a.mix(b, 1f).disc)
        assertEquals(ColorUtils.blendARGB(a.disc, b.disc, 0.5f), a.mix(b, 0.5f).disc)
    }

    @Test fun snappedColorsStayReadableAndSitOnAPleasantHue() {
        val olive = 0xFF8A8A2A.toInt() // a sickly olive-yellow sample
        val p = Palette.seeded(0xFFEEEED8.toInt(), theme, accentSeed = olive, snap = true)
        readable(p)
        val deg = Math.toDegrees(DoubleArray(3).also { ColorUtils.colorToLAB(p.pressed, it) }.let { Math.atan2(it[2], it[1]) }).let { (it + 360) % 360 }
        assertEquals(135.0, deg, 4.0) // olive (past 95°) lands on green; gold is no longer a snap hue
        for (h in 0 until 360 step 7) readable(Palette.seeded(Palette.Lab.color(92.0, 14.0, Math.toRadians(h.toDouble())), theme, snap = true))
    }

    @Test fun aWarmSnapInDarkModeKeepsTheDeepKeysCharcoalNotBrown() {
        fun lch(c: Int) = DoubleArray(3).also { ColorUtils.colorToLAB(c, it) }.let { Triple(it[0], Math.hypot(it[1], it[2]), (Math.toDegrees(Math.atan2(it[2], it[1])) + 360) % 360) }
        // a dark app (follow the app's light or dark) with an orange-gold icon accent: the case that went olive
        for (accent in intArrayOf(0xFFFF9F1C.toInt(), 0xFFD87654.toInt(), 0xFFE0B040.toInt())) {
            val seeded = Palette.seeded(0xFF202125.toInt(), theme, followApp = true, accentSeed = accent, snap = true)
            assertTrue(seeded.dark && seeded.neutralDark)
            readable(seeded)
            val keys = Palette.keyboardPalette(seeded)
            readable(keys)
            for ((name, c) in listOf("keys" to keys.bloomKey, "function keys" to keys.diagonal, "notes" to keys.center,
                    "bar keys" to seeded.bloomKey, "bar function keys" to seeded.diagonal, "bar letters" to seeded.letters, "bar notes" to seeded.center)) {
                assertTrue(lch(c).second <= Palette.NEUTRAL_DARK_CHROMA + 1.0, "$name stay near-neutral, not brown: " + String.format("#%06X", c and 0xFFFFFF))
            }
            // the strong key still carries the warm hue, light
            val (l, ch, h) = lch(keys.pressed)
            assertTrue(l > 70 && ch > 15 && Palette.warmHue(Math.toRadians(h)), "↵ stays a light warm color")
        }
        // a cool snap in dark mode keeps its tinted keys, and a warm snap in light mode its cream ones
        assertFalse(Palette.seeded(0xFF202125.toInt(), theme, followApp = true, accentSeed = 0xFF3D7BE0.toInt(), snap = true).neutralDark)
        assertFalse(Palette.seeded(0xFFF2F2F4.toInt(), theme, followApp = true, accentSeed = 0xFFFF9F1C.toInt(), snap = true).neutralDark)
        // and without snapping nothing changes
        assertFalse(Palette.seeded(0xFF202125.toInt(), theme, followApp = true, accentSeed = 0xFFFF9F1C.toInt()).neutralDark)
    }

    @Test fun snapHueRoundsToTheNearestPleasantHue() {
        assertEquals(55.0, Math.toDegrees(Palette.snapHue(Math.toRadians(62.0))), 0.01)
        assertEquals(345.0, Math.toDegrees(Palette.snapHue(Math.toRadians(2.0))), 0.01)
        // Firefox's icon accent (#B38A36, hue 82°) and other orange-yellows go to terracotta, not gold
        assertEquals(55.0, Math.toDegrees(Palette.snapHue(Math.toRadians(82.0))), 0.01)
        assertEquals(55.0, Math.toDegrees(Palette.snapHue(Math.toRadians(90.0))), 0.01)
    }

    private val terracotta = 0xFFC8744A.toInt()

    @Test fun aSolarizedLightAppRoundsToSolarizedLightNotTerracotta() {
        // base3 and base2, then shades apps really show for them
        for (seed in longArrayOf(0xFFFDF6E3, 0xFFEEE8D5, 0xFFFEF5E2, 0xFFFFFBEF, 0xFFF2EBD9)) {
            val p = Palette.seeded(seed.toInt(), theme, accentSeed = terracotta, snap = true)
            assertEquals(0xFFFDF6E3.toInt(), p.disc, String.format("#%06X", seed and 0xFFFFFF))
            assertBlue(p.pressed)
            readable(p)
            val keys = Palette.keyboardPalette(p)
            assertBlue(keys.pressed)
            assertEquals(0xFFEEE8D5.toInt(), keys.bloomKey)
            readable(keys)
        }
    }

    @Test fun aSolarizedDarkAppRoundsToSolarizedDark() {
        val night = nightTheme()
        for (seed in longArrayOf(0xFF002B36, 0xFF073642, 0xFF012B36)) {
            val p = Palette.seeded(seed.toInt(), night, accentSeed = terracotta, snap = true)
            assertEquals(0xFF002B36.toInt(), p.disc)
            assertTrue(p.dark)
            assertBlue(p.pressed)
            readable(p)
            readable(Palette.keyboardPalette(p))
        }
    }

    @Test fun solarizedKeepsTheSystemsModeUnlessFollowingTheApp() {
        val base03 = 0xFF002B36.toInt()
        assertEquals(0xFFFDF6E3.toInt(), Palette.seeded(base03, theme, snap = true).disc)
        assertEquals(base03, Palette.seeded(base03, theme, followApp = true, snap = true).disc)
    }

    @Test fun otherBackgroundsAreNotSolarized() {
        // white, Material's surfaces, warm grays, a yellow-green, and common dark blues
        for (c in longArrayOf(0xFFFFFFFF, 0xFFFFFBFE, 0xFFFAF9F5, 0xFFF0EEE6, 0xFFFFF8F0, 0xFFEEEED8, 0xFFE2ECE4,
                0xFF000000, 0xFF0D1117, 0xFF1E293B, 0xFF0F172A, 0xFF17212B, 0xFF1F2C34, 0xFF111B21, 0xFF103A20))
            assertFalse(Palette.isSolarized(Palette.Lab.of(c.toInt())), String.format("#%06X", c and 0xFFFFFF))
        // and with rounding off, the app's own color stays
        assertEquals(0xFFEEE8D5.toInt(), Palette.seeded(0xFFEEE8D5.toInt(), theme).disc)
    }

    @Test fun theFadeIntoSolarizedDoesNotJump() {
        val from = Palette.seeded(0xFFE2ECE4.toInt(), theme)
        val to = Palette.seeded(0xFFFDF6E3.toInt(), theme, snap = true)
        var last = Palette.keyboardPalette(from).bloomKey
        for (i in 1..20) {
            val now = Palette.keyboardPalette(from.mix(to, i / 20f)).bloomKey
            assertTrue(kotlin.math.abs(lightness(now) - lightness(last)) < 3, "step $i")
            last = now
        }
        assertEquals(Palette.keyboardPalette(to).bloomKey, last)
    }

    private fun assertBlue(c: Int) {
        val deg = (Math.toDegrees(Palette.Lab.of(c).h) + 360) % 360
        assertTrue(deg in 235.0..285.0, "blue, not hue $deg")
    }
}
