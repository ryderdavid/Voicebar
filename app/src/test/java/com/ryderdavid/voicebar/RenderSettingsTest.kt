package com.ryderdavid.voicebar

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import com.ryderdavid.voicebar.voice.UsageLog
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Duration
import kotlin.test.Test

/** Not a check: renders each settings page, light and dark, into app/build/previews/settings/. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w400dp-h900dp-port-xxhdpi")
class RenderSettingsTest {

    @Test fun light() = renderAll("light")

    @Config(qualifiers = "+night")
    @Test fun dark() = renderAll("dark")

    /** A populated cost page with sample traffic spread across the week. */
    @Config(qualifiers = "w411dp-h1200dp")
    @Test fun costTracking() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val prefs = ctx.getSharedPreferences("usage", android.content.Context.MODE_PRIVATE)
        var now = System.currentTimeMillis() - 6 * 24 * UsageLog.HOUR_MS
        val log = UsageLog(object : UsageLog.Store {
            override fun read() = prefs.getString("hours", null)
            override fun write(json: String) = prefs.edit { putString("hours", json) }
        }) { now }
        log.clear()
        for (minutes in listOf(26, 48, 33, 72, 52, 16, 42)) {
            log.addAudio(minutes * 60_000L)
            log.addClaude("claude-haiku-5-5", minutes * 21_000L, minutes * 800L)
            now += 24 * UsageLog.HOUR_MS
        }
        renderPage("cost-tracking", Page.COST_TRACKING) { }
    }

    /** Home with the old (pre-1.0) app still installed: the moving card, then setup and the rest. */
    @Config(qualifiers = "w411dp-h1700dp")
    @Test fun homeMoving() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        shadowOf(ctx.packageManager).installPackage(android.content.pm.PackageInfo().apply {
            packageName = Migration.OLD_PACKAGE
            applicationInfo = android.content.pm.ApplicationInfo().apply { packageName = Migration.OLD_PACKAGE }
        })
        val out = File("build/previews/settings").apply { mkdirs() }
        val intent = Intent(ctx, SettingsActivity::class.java).putExtra(SettingsActivity.EXTRA_PAGE, Page.HOME.name)
        val controller = Robolectric.buildActivity(SettingsActivity::class.java, intent).setup()
        repeat(10) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100)) }
        val root = controller.get().window.decorView
        val bmp = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bmp))
        File(out, "home-moving.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        controller.pause().stop().destroy()
    }

    @Config(qualifiers = "w454dp-h2000dp-port-440dpi")
    @Test fun liveEngines() = renderPage("live-engines", Page.VOICE) { putString(Prefs.SPEECH_ENGINE, "soniox") }

    @Config(qualifiers = "w454dp-h2000dp-port-440dpi")
    @Test fun liveKeys() = renderPage("live-keys", Page.KEYS) {}

    /** The Look page whole, to see the bar-layout options with their live previews. */
    @Config(qualifiers = "w454dp-h2000dp-port-440dpi")
    @Test fun lookTall() = renderLook("look-tall")

    @Config(qualifiers = "w454dp-h2000dp-port-night-440dpi")
    @Test fun lookTallDark() = renderLook("look-tall-dark")

    /** The Look page down to the words-around rows (the switch and the model's status). */
    @Config(qualifiers = "w454dp-h2800dp-port-440dpi")
    @Test fun lookWordsAround() = renderLook("look-words-around")

    /** Millennial mode's checks: search boxes on, then everywhere on top (the other two checked and dimmed). */
    @Config(qualifiers = "w454dp-h900dp-port-440dpi")
    @Test fun millennialSearch() = renderPage("millennial-search", Page.TYPING) { putBoolean(Prefs.MILLENNIAL_IN_SEARCH, true); putBoolean(Prefs.MILLENNIAL_IN_ALL, false) }

    @Config(qualifiers = "w454dp-h900dp-port-440dpi")
    @Test fun millennialEverywhere() = renderPage("millennial-everywhere", Page.TYPING) { putBoolean(Prefs.MILLENNIAL_IN_SEARCH, true); putBoolean(Prefs.MILLENNIAL_IN_ALL, true) }

    /** The Look page with the floating style chosen: its previews show the pill with room around it. */
    @Config(qualifiers = "w454dp-h1400dp-port-440dpi")
    @Test fun lookFloating() = renderPage("look-floating", Page.BAR) { putString(Prefs.BAR_STYLE, Prefs.BAR_STYLE_FLOATING) }

    private fun renderLook(name: String) = renderPage(name, Page.BAR) { }

    private fun renderPage(name: String, page: Page, prefs: android.content.SharedPreferences.Editor.() -> Unit) {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        Prefs.get(ctx).edit { clear(); prefs() }
        val out = File("build/previews/settings").apply { mkdirs() }
        val intent = Intent(ctx, SettingsActivity::class.java).putExtra(SettingsActivity.EXTRA_PAGE, page.name)
        val controller = Robolectric.buildActivity(SettingsActivity::class.java, intent).setup()
        repeat(10) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100)) }
        val root = controller.get().window.decorView
        val bmp = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bmp))
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        controller.pause().stop().destroy()
    }

    private fun renderAll(mode: String) {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        Prefs.get(ctx).edit { clear() }
        val out = File("build/previews/settings").apply { mkdirs() }
        for (page in Page.entries) {
            val intent = Intent(ctx, SettingsActivity::class.java).putExtra(SettingsActivity.EXTRA_PAGE, page.name)
            val controller = Robolectric.buildActivity(SettingsActivity::class.java, intent).setup()
            repeat(10) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100)) }
            val root = controller.get().window.decorView
            val bmp = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            root.draw(Canvas(bmp))
            File(out, "$mode-${page.ordinal}-${page.name.lowercase()}.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            controller.pause().stop().destroy()
        }
        @Suppress("UNUSED_VARIABLE") val unused = RuntimeEnvironment.getApiLevel()
    }
}
