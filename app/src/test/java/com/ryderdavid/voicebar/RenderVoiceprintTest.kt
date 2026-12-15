package com.ryderdavid.voicebar

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import com.ryderdavid.voicebar.voice.VoiceReference
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Duration
import kotlin.test.Test

/** Not a check: the voice sample page in a few states and its row on the Voice page, into app/build/previews/voiceprint/. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RenderVoiceprintTest {
    @Config(qualifiers = "w454dp-h1700dp-port-440dpi")
    @Test fun light() = renderAll("light")

    @Config(qualifiers = "w454dp-h1700dp-port-night-440dpi")
    @Test fun dark() = renderAll("dark")

    @Config(qualifiers = "w454dp-h2900dp-port-440dpi")
    @Test fun voicePage() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        Prefs.get(ctx).edit { clear(); putBoolean(Prefs.SETUP_DONE, true) }
        VoiceReference.save(ctx, ByteArray(32000))
        val intent = Intent(ctx, SettingsActivity::class.java).putExtra(SettingsActivity.EXTRA_PAGE, Page.VOICE.name)
        val controller = Robolectric.buildActivity(SettingsActivity::class.java, intent).setup()
        snap(controller.get(), "voice-page")
        controller.pause().stop().destroy()
    }

    private val none = object : VoiceprintActions {
        override fun record() {}
        override fun stopRecording() {}
        override fun forget() {}
    }

    private fun renderAll(mode: String) {
        val frames = listOf(
            "1-fresh" to VoiceprintState(),
            "2b-room" to VoiceprintState(rec = Rec.Room),
            "2c-noisy" to VoiceprintState(rec = Rec.Noisy),
            "3-recording" to VoiceprintState(rec = Rec.Listening(12.4f, 0.55f)),
            "4-saved" to VoiceprintState(hasSample = true, rec = Rec.Done),
        )
        for ((name, state) in frames) {
            val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
            controller.get().setContent { VoicebarTheme { VoiceprintScreen(state, none) {} } }
            snap(controller.get(), "$mode-$name")
            controller.pause().stop().destroy()
        }
    }

    private fun snap(a: android.app.Activity, name: String) {
        repeat(12) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100)) }
        val out = File("build/previews/voiceprint").apply { mkdirs() }
        val root = a.window.decorView
        val bmp = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bmp))
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
