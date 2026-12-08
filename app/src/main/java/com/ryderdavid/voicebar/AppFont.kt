package com.ryderdavid.voicebar

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Typeface
import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight

/**
 * The app's typeface: the phone's own, or Google Sans Flex (SIL Open Font License, shipped in
 * assets/fonts), which is what Pixel phones show. One switch in Settings covers the bar, the keys and the settings pages.
 */
object AppFont {
    private const val FILE = "fonts/GoogleSansFlex.ttf"
    @Volatile private var google = false
    private var listener: SharedPreferences.OnSharedPreferenceChangeListener? = null
    private val faces = HashMap<Int, Typeface>()

    /** Reads the switch and follows it. Safe to call again. */
    fun init(context: Context) {
        val app = context.applicationContext
        val prefs = Prefs.get(app)
        google = prefs.getBoolean(Prefs.GOOGLE_FONT, Prefs.DEFAULT_GOOGLE_FONT)
        if (listener == null) {
            listener = SharedPreferences.OnSharedPreferenceChangeListener { p, key ->
                if (key == Prefs.GOOGLE_FONT) google = p.getBoolean(Prefs.GOOGLE_FONT, Prefs.DEFAULT_GOOGLE_FONT)
            }.also { prefs.registerOnSharedPreferenceChangeListener(it) }
        }
        appContext = app
    }

    @Volatile private var appContext: Context? = null

    private fun googleFace(weight: Int): Typeface? {
        val ctx = appContext ?: return null
        return synchronized(faces) {
            faces[weight] ?: runCatching {
                Typeface.Builder(ctx.assets, FILE).setFontVariationSettings("'wght' $weight").build()
            }.getOrNull()?.also { faces[weight] = it }
        }
    }

    fun regular(): Typeface = if (google) googleFace(400) ?: Typeface.DEFAULT else Typeface.DEFAULT
    fun medium(): Typeface = if (google) googleFace(500) ?: Typeface.DEFAULT else Typeface.create("sans-serif-medium", Typeface.NORMAL)
    fun bold(): Typeface = if (google) googleFace(700) ?: Typeface.DEFAULT_BOLD else Typeface.DEFAULT_BOLD

    /** For the settings pages: Google Sans Flex in each weight, or null for the phone's own. */
    fun family(context: Context, on: Boolean = Prefs.get(context).getBoolean(Prefs.GOOGLE_FONT, Prefs.DEFAULT_GOOGLE_FONT)): FontFamily? {
        if (!on) return null
        fun f(w: FontWeight) = Font(FILE, context.assets, w, variationSettings = FontVariation.Settings(FontVariation.weight(w.weight)))
        return runCatching { FontFamily(f(FontWeight.Normal), f(FontWeight.Medium), f(FontWeight.SemiBold), f(FontWeight.Bold)) }.getOrNull()
    }

    fun Typography.with(family: FontFamily?): Typography {
        if (family == null) return this
        fun TextStyle.f() = copy(fontFamily = family)
        return copy(
            displayLarge = displayLarge.f(), displayMedium = displayMedium.f(), displaySmall = displaySmall.f(),
            headlineLarge = headlineLarge.f(), headlineMedium = headlineMedium.f(), headlineSmall = headlineSmall.f(),
            titleLarge = titleLarge.f(), titleMedium = titleMedium.f(), titleSmall = titleSmall.f(),
            bodyLarge = bodyLarge.f(), bodyMedium = bodyMedium.f(), bodySmall = bodySmall.f(),
            labelLarge = labelLarge.f(), labelMedium = labelMedium.f(), labelSmall = labelSmall.f(),
        )
    }
}
