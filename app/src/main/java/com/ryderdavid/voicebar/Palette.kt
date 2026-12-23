package com.ryderdavid.voicebar

import android.content.Context
import androidx.core.graphics.ColorUtils
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Material 3 tonal roles for the keyboard. On Android 12+ the theme resources point at the system's
 * dynamic (wallpaper) palette; older versions get a fixed blue palette. Light and dark come from
 * the values / values-night resource split.
 *
 * [seeded] builds the same roles from one color instead: the app's own color, read just above the
 * bar, so the keyboard sits in the app rather than on a gray band under it.
 */
class Palette private constructor(
    val disc: Int, val cardinal: Int, val onCardinal: Int,
    val diagonal: Int, val onDiagonal: Int,
    val letters: Int, val onLetters: Int,
    val center: Int, val onCenter: Int,
    val pressed: Int, val onPressed: Int,
    val navStrip: Int,
    val discard: Int, val onDiscard: Int, val error: Int, val onError: Int,
    val bloomKey: Int, val onBloomKey: Int,
    val command: Int, val onCommand: Int,
    val outline: Int,
    /** Dark mode (the menu's surfaces need more separation there). */
    val dark: Boolean,
    /** 0 to 1: how far the keys take the accent's hue instead of the approved blue (1 while matching an app). */
    val tint: Float = 0f,
    /**
     * Dark mode with a warm snapped accent (orange, gold): the dark key surfaces stay a near-neutral
     * charcoal and only the light parts (text, the strong keys) carry the hue, because orange and gold
     * at a deep tone are brown and olive.
     */
    val neutralDark: Boolean = false,
    /** 0 to 1: how far the keyboard's keys take the Solarized palette's own colors instead of a tinted blue. */
    val solarized: Float = 0f,
) {
    constructor(context: Context) : this(
        disc = context.getColor(R.color.bk_surface_container),
        cardinal = context.getColor(R.color.bk_surface_container_highest),
        onCardinal = context.getColor(R.color.bk_on_surface_variant),
        diagonal = context.getColor(R.color.bk_secondary_container),
        onDiagonal = context.getColor(R.color.bk_on_secondary_container),
        letters = context.getColor(R.color.bk_tertiary_container),
        onLetters = context.getColor(R.color.bk_on_tertiary_container),
        center = context.getColor(R.color.bk_primary_container),
        onCenter = context.getColor(R.color.bk_on_primary_container),
        pressed = context.getColor(R.color.bk_primary),
        onPressed = context.getColor(R.color.bk_on_primary),
        navStrip = context.getColor(R.color.bk_nav_strip),
        discard = context.getColor(R.color.bk_error_container),
        onDiscard = context.getColor(R.color.bk_on_error_container),
        error = context.getColor(R.color.bk_error),
        onError = context.getColor(R.color.bk_on_error),
        bloomKey = context.getColor(R.color.bk_surface_bright),
        onBloomKey = context.getColor(R.color.bk_on_surface),
        command = context.getColor(R.color.bk_command),
        onCommand = context.getColor(R.color.bk_on_command),
        outline = context.getColor(R.color.bk_outline_variant),
        dark = (context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES,
    )

    /**
     * The ⋮ menu uses the settings screens' pair: a solid surface-container panel ([disc]) with
     * surface-bright cards ([tile]), so it separates the same way in light and dark. (It used to be a
     * see-through panel, which in dark mode mixed out to the cards' own tone.)
     */
    val tile get() = bloomKey

    /** Part way from this palette to [to] ([t] 0 to 1), for a short fade when the app's color changes. */
    fun mix(to: Palette, t: Float): Palette {
        if (t <= 0f) return this
        if (t >= 1f) return to
        fun m(a: Int, b: Int) = ColorUtils.blendARGB(a, b, t)
        return Palette(
            m(disc, to.disc), m(cardinal, to.cardinal), m(onCardinal, to.onCardinal),
            m(diagonal, to.diagonal), m(onDiagonal, to.onDiagonal),
            m(letters, to.letters), m(onLetters, to.onLetters),
            m(center, to.center), m(onCenter, to.onCenter),
            m(pressed, to.pressed), m(onPressed, to.onPressed),
            m(navStrip, to.navStrip),
            m(discard, to.discard), m(onDiscard, to.onDiscard), m(error, to.error), m(onError, to.onError),
            m(bloomKey, to.bloomKey), m(onBloomKey, to.onBloomKey),
            m(command, to.command), m(onCommand, to.onCommand),
            m(outline, to.outline),
            if (t < 0.5f) dark else to.dark,
            tint + (to.tint - tint) * t,
            if (t < 0.5f) neutralDark else to.neutralDark,
            solarized + (to.solarized - solarized) * t,
        )
    }

    companion object {
        /** Approved keyboard tones; the surrounding app surface remains untouched. */
        fun keyboardPalette(source: Palette): Palette {
            val dark = Palette.Lab.of(source.disc).l < 50.0
            // the approved blue, its hue turned toward the accent's as the app's color takes over
            val target = Lab.of(source.pressed).h
            fun color(light: Long, night: Long): Int {
                val c = (if (dark) night else light).toInt()
                if (source.tint <= 0f) return c
                val lab = Lab.of(c)
                val a = lab.c * cos(lab.h) * (1 - source.tint) + lab.c * cos(target) * source.tint
                val b = lab.c * sin(lab.h) * (1 - source.tint) + lab.c * sin(target) * source.tint
                // a warm hue at a deep tone is brown: such a key keeps only a trace of it
                val chroma = if (dark && source.neutralDark && lab.l < 50) minOf(hypot(a, b), NEUTRAL_DARK_CHROMA) else hypot(a, b)
                return Lab.color(lab.l, chroma, atan2(b, a))
            }
            val keys = Palette(
                disc = source.disc, cardinal = source.cardinal, navStrip = source.navStrip,
                discard = source.discard, onDiscard = source.onDiscard,
                error = source.error, onError = source.onError,
                command = source.command, onCommand = source.onCommand, outline = source.outline,
                bloomKey = color(0xFFDDE3EE, 0xFF30394D),
                onBloomKey = color(0xFF202B42, 0xFFE2E8F5),
                diagonal = color(0xFFCBD8F6, 0xFF3D4D73),
                onDiagonal = color(0xFF263D78, 0xFFDCE5FC),
                center = color(0xFFDCE5FC, 0xFF354565),
                onCenter = color(0xFF263D78, 0xFFDCE5FC),
                pressed = color(0xFF3455CF, 0xFFB4C5FF),
                onPressed = color(0xFFFFFFFF, 0xFF14265B),
                letters = color(0xFF3455CF, 0xFFB4C5FF),
                onLetters = color(0xFFFFFFFF, 0xFF14265B),
                onCardinal = KeyContrast.inkFor(color(0xFF202B42, 0xFFE2E8F5), source.disc),
                dark = dark,
                neutralDark = source.neutralDark && dark,
            )
            if (source.solarized <= 0f) return keys
            val s = solarizedPalette(dark, source)
            // the surfaces and theme colors are the source's already; only the keys change
            return keys.mix(Palette(
                disc = source.disc, cardinal = source.cardinal, navStrip = source.navStrip,
                discard = source.discard, onDiscard = source.onDiscard,
                error = source.error, onError = source.onError,
                command = source.command, onCommand = source.onCommand, outline = source.outline,
                bloomKey = if (dark) s.bloomKey else SOL_BASE2, onBloomKey = s.onBloomKey,
                diagonal = s.diagonal, onDiagonal = s.onDiagonal,
                center = s.center, onCenter = s.onCenter,
                pressed = s.pressed, onPressed = s.onPressed,
                letters = s.pressed, onLetters = s.onPressed,
                onCardinal = KeyContrast.inkFor(s.onBloomKey, source.disc),
                dark = dark,
            ), source.solarized)
        }
    

        /**
         * The keyboard's roles built from [seed], the app's color behind the bar. The bar's surface is
         * the seed itself; the keys are a lighter (or, on a dark app, a lighter-than-the-surface) tone
         * of its hue, the function keys a mid tone, and the strong keys a deep (or, dark, a light)
         * tone. A gray app takes its accents from [theme] instead, so ↵ and the recording pill still
         * have color. Red for throwing away, and the command purple, stay the theme's.
         *
         * Light or dark is the system's unless [followApp] (an experiment) takes the app's own. Otherwise it is always the system's ([theme]'s), never the app's: an app on the other side
         * (a white page in dark mode) lends only its hue, at a surface tone of the system's mode.
         */
        /**
         * The theme's own surface with [accent] for its buttons and keys: for an app whose screen
         * can't be read (it blocks screenshots), where only its icon's color is known.
         */
        fun accented(accent: Int, theme: Palette, snap: Boolean = false): Palette = seeded(theme.disc, theme, false, accent, snap)

        fun seeded(seed: Int, theme: Palette, followApp: Boolean = false, accentSeed: Int? = null, snap: Boolean = false): Palette {
            val raw = Lab.of(seed or 0xFF000000.toInt())
            if (snap && isSolarized(raw)) return solarizedPalette(if (followApp) raw.l < 50.0 else theme.dark, theme)
            // snap (experiment): the hue rounds to the nearest of a few pleasant ones, and the surface keeps
            // only a gentle tint of it, so a muddy or neon sample can't make a sickly keyboard
            val app = if (snap && raw.c >= MIN_CHROMA) Lab(raw.l, minOf(raw.c, SNAP_SURFACE_CHROMA), snapHue(raw.h)) else raw
            val dark = if (followApp) app.l < 50.0 else theme.dark
            val surface = if ((app.l < 50.0) == dark) (if (snap && raw.c >= MIN_CHROMA) Lab.color(app.l, app.c, app.h) else seed or 0xFF000000.toInt())
                else Lab.color(if (dark) DARK_SURFACE_L else LIGHT_SURFACE_L, minOf(app.c, RETONED_CHROMA), app.h)
            val s = Lab.of(surface)
            // the accents' hue: the app's own, unless it's nearly gray
            val found = accentSeed?.let { Lab.of(it) }
            val accent = when {
                found != null && snap -> Lab(found.l, found.c, snapHue(found.h))
                found != null -> found
                app.c >= MIN_CHROMA -> app
                else -> Lab.of(theme.pressed)
            }
            // a found accent can be neon: its hue is kept, its strength eased (warm hues, which go
            // brown and muddy at a deep tone, a little more when snapping)
            val cap = if (snap && warmHue(accent.h)) SNAP_WARM_CAP else ACCENT_CHROMA_CAP
            val ac = if (accentSeed != null) minOf(accent.c, cap) else accent.c
            val h = accent.h
            // dark mode, snapped to orange or gold: the deep tones go charcoal instead of brown and olive
            val neutral = snap && dark && warmHue(h)
            // the letters' hue sits 60° on; from gold that is olive-green, so a warm snap keeps the accent's own
            val tert = if (neutral) h else h + Math.toRadians(60.0)
            fun tone(l: Double, c: Double, hue: Double = s.h) =
                Lab.color(l.coerceIn(0.0, 100.0), if (neutral && l < 50) minOf(c, NEUTRAL_DARK_CHROMA) else c, hue)
            val sc = s.c
            // the menus' surface (cardinal): a gray app would leave it plain gray beside tinted keys,
            // so it takes a light tint of the accent hue
            val menuHue = if (sc < MIN_CHROMA) h else s.h
            val menuChroma = if (sc < MIN_CHROMA) maxOf(sc * 1.05, minOf(ac * 0.3, 9.0)) else sc * 1.05
            return if (!dark) Palette(
                disc = surface,
                cardinal = tone(s.l - 7, menuChroma, menuHue),
                onCardinal = tone(30.0, minOf(sc, 10.0)),
                diagonal = tone(minOf(86.0, s.l - 12).coerceAtLeast(74.0), maxOf(ac * 0.6, 14.0), h),
                onDiagonal = tone(12.0, minOf(maxOf(ac * 0.5, 10.0), 24.0), h),
                letters = tone(88.0, 22.0, tert),
                onLetters = tone(12.0, 14.0, tert),
                center = tone(88.0, maxOf(ac * 0.8, 24.0), h),
                onCenter = tone(12.0, 20.0, h),
                pressed = tone(40.0, maxOf(ac, 38.0), h),
                onPressed = 0xFFFFFFFF.toInt(),
                navStrip = surface,
                discard = theme.discard, onDiscard = theme.onDiscard, error = theme.error, onError = theme.onError,
                bloomKey = tone(maxOf(s.l + 5, 97.0).coerceAtMost(99.0), sc * 0.3),
                onBloomKey = tone(10.0, minOf(sc, 6.0)),
                command = theme.command, onCommand = theme.onCommand,
                outline = tone(s.l - 13, sc * 0.7),
                dark = false,
                tint = 1f,
            ) else Palette(
                disc = surface,
                cardinal = tone(s.l + 6, menuChroma, menuHue),
                onCardinal = tone(80.0, minOf(sc, 10.0)),
                diagonal = tone((s.l + 22).coerceIn(28.0, 40.0), maxOf(ac * 0.6, 14.0), h),
                onDiagonal = tone(90.0, minOf(maxOf(ac * 0.4, 8.0), 18.0), h),
                letters = tone(32.0, 22.0, tert),
                onLetters = tone(90.0, 12.0, tert),
                center = tone(30.0, maxOf(ac * 0.7, 24.0), h),
                onCenter = tone(90.0, 16.0, h),
                pressed = tone(80.0, maxOf(ac * 0.8, 30.0), h),
                onPressed = tone(20.0, maxOf(ac * 0.6, 28.0), h),
                navStrip = surface,
                discard = theme.discard, onDiscard = theme.onDiscard, error = theme.error, onError = theme.onError,
                bloomKey = tone((s.l + 14).coerceAtLeast(26.0), sc * 0.55),
                onBloomKey = tone(93.0, minOf(sc, 6.0)),
                command = theme.command, onCommand = theme.onCommand,
                outline = tone(s.l + 12, sc * 0.6),
                dark = true,
                tint = 1f,
                neutralDark = neutral,
            )
        }

        private const val SOL_BASE03 = 0xFF002B36.toInt()
        private const val SOL_BASE02 = 0xFF073642.toInt()
        private const val SOL_BASE2 = 0xFFEEE8D5.toInt()
        private const val SOL_BASE3 = 0xFFFDF6E3.toInt()

        /**
         * A Solarized background, or a shade an app has mixed from one. Light: a cream of its hue
         * (about 95°), from the lighter raised cards to base2. Dark: close to base03 or base02.
         */
        internal fun isSolarized(c: Lab): Boolean {
            if (c.l >= 90.0) return (Math.toDegrees(c.h) + 360) % 360 in 84.0..104.0 && c.c in 5.5..14.0
            if (c.l !in 11.0..25.0) return false
            val a = c.c * cos(c.h); val b = c.c * sin(c.h)
            return intArrayOf(SOL_BASE03, SOL_BASE02).any { val s = Lab.of(it); hypot(a - s.c * cos(s.h), b - s.c * sin(s.h)) <= 4.0 }
        }

        /**
         * Solarized Light or Dark, with its blue as the accent (a step deeper or lighter than #268BD2,
         * so icons on it can be read). Red for throwing away and the command purple stay [theme]'s.
         */
        private fun solarizedPalette(dark: Boolean, theme: Palette): Palette {
            fun c(v: Long) = v.toInt()
            return if (!dark) Palette(
                disc = SOL_BASE3, navStrip = SOL_BASE3,
                cardinal = SOL_BASE2, onCardinal = SOL_BASE02,
                diagonal = c(0xFFDDD6C1), onDiagonal = SOL_BASE02,
                letters = c(0xFFD3E3E4), onLetters = SOL_BASE02,
                center = c(0xFFD3E3E4), onCenter = SOL_BASE02,
                pressed = c(0xFF1C6CA6), onPressed = c(0xFFFFFFFF),
                discard = theme.discard, onDiscard = theme.onDiscard, error = theme.error, onError = theme.onError,
                bloomKey = c(0xFFFFFCF3), onBloomKey = SOL_BASE02,
                command = theme.command, onCommand = theme.onCommand,
                outline = c(0xFFD3CBB7), dark = false, tint = 1f, solarized = 1f,
            ) else Palette(
                disc = SOL_BASE03, navStrip = SOL_BASE03,
                cardinal = SOL_BASE02, onCardinal = SOL_BASE2,
                diagonal = c(0xFF1B4F5C), onDiagonal = SOL_BASE2,
                letters = c(0xFF14465E), onLetters = SOL_BASE2,
                center = c(0xFF14465E), onCenter = SOL_BASE2,
                pressed = c(0xFF5AAEE6), onPressed = SOL_BASE03,
                discard = theme.discard, onDiscard = theme.onDiscard, error = theme.error, onError = theme.onError,
                bloomKey = c(0xFF0F4351), onBloomKey = SOL_BASE2,
                command = theme.command, onCommand = theme.onCommand,
                outline = c(0xFF2A5661), dark = true, tint = 1f, solarized = 1f,
            )
        }

        /**
         * CIELAB hues (degrees) that look good as a keyboard's accent. Gold, olive and lime are left out on
         * purpose: gold (85°) looked ugly in light and dark alike, so orange-yellow icons (Firefox's
         * flame) round to the terracotta at 55° instead.
         */
        private val SNAP_HUES = doubleArrayOf(30.0, 55.0, 135.0, 175.0, 215.0, 255.0, 285.0, 315.0, 345.0)
        const val SNAP_SURFACE_CHROMA = 14.0
        const val SNAP_WARM_CAP = 32.0
        /** The most chroma a deep-toned key keeps in dark mode under a warm snapped accent: a warm charcoal. */
        const val NEUTRAL_DARK_CHROMA = 4.0

        /** Orange to gold (CIELAB 50° to 125°): hues that go brown and muddy at a deep tone. */
        internal fun warmHue(h: Double) = Math.toDegrees(h).let { (it % 360 + 360) % 360 } in 50.0..125.0

        /** [h] (radians) rounded to the nearest pleasant hue. */
        internal fun snapHue(h: Double): Double {
            val deg = (Math.toDegrees(h) % 360 + 360) % 360
            fun gap(a: Double) = Math.abs(((a - deg + 540) % 360) - 180)
            return Math.toRadians(SNAP_HUES.minByOrNull { gap(it) }!!)
        }

        /** Below this (CIELAB chroma) an app counts as gray, and the accents keep the theme's hue. */
        const val MIN_CHROMA = 4.0
        /** The most chroma a screen-found accent keeps. */
        const val ACCENT_CHROMA_CAP = 45.0
        /** The surface tone (CIELAB lightness) an app of the other mode is moved to: dark mode's, light mode's. */
        const val DARK_SURFACE_L = 12.0
        const val LIGHT_SURFACE_L = 95.0
        /** How much of such an app's color is kept: a tint, not its full strength at a tone it never had. */
        const val RETONED_CHROMA = 12.0
    }

    /** A color in CIELAB by lightness, chroma and hue (radians). */
    internal class Lab(val l: Double, val c: Double, val h: Double) {
        companion object {
            fun of(color: Int): Lab {
                val out = DoubleArray(3)
                ColorUtils.colorToLAB(color, out)
                return Lab(out[0], hypot(out[1], out[2]), atan2(out[2], out[1]))
            }

            /** The nearest displayable color: chroma is eased off until it fits, so the lightness holds. */
            fun color(l: Double, c: Double, h: Double): Int {
                var chroma = c
                repeat(12) {
                    val a = chroma * cos(h)
                    val b = chroma * sin(h)
                    val xyz = DoubleArray(3)
                    ColorUtils.LABToXYZ(l, a, b, xyz)
                    if (inGamut(xyz)) return ColorUtils.XYZToColor(xyz[0], xyz[1], xyz[2])
                    chroma *= 0.8
                }
                return ColorUtils.LABToColor(l, 0.0, 0.0)
            }

            private fun inGamut(xyz: DoubleArray): Boolean {
                val x = xyz[0] / 100; val y = xyz[1] / 100; val z = xyz[2] / 100
                val r = x * 3.2406 + y * -1.5372 + z * -0.4986
                val g = x * -0.9689 + y * 1.8758 + z * 0.0415
                val b = x * 0.0557 + y * -0.2040 + z * 1.0570
                val e = -0.002
                return r >= e && g >= e && b >= e && r <= 1.002 && g <= 1.002 && b <= 1.002
            }
        }
    }
}
