package com.ryderdavid.voicebar

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import androidx.activity.compose.setContent
import com.ryderdavid.voicebar.extensions.Extensions
import com.ryderdavid.voicebar.extensions.Manifest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Duration

/** Pictures of a caught passcode in the strip, on the letters and the number pad (-Prender; build/previews/passcodes). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w440dp-h900dp-xhdpi")
class RenderPasscodesTest {
    private val out = File("build/previews/passcodes").apply { mkdirs() }

    private fun save(name: String, v: View) {
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(bmp))
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun strip(name: String, pad: PopKeys.Pad?) {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val dock = DockView(activity, null)
        activity.setContentView(dock)
        dock.testSetBottomInset(0); dock.numberPad = pad; dock.reloadSettings(); dock.openKeys(remember = false); dock.testKeys.reset(); dock.settle()
        fun lay() {
            dock.measure(View.MeasureSpec.makeMeasureSpec(880, View.MeasureSpec.EXACTLY), 0)
            dock.layout(0, 0, 880, dock.measuredHeight); dock.settle()
        }
        lay()
        // arrives while the keys are already up
        dock.keyStripChoices = listOf(StripChoice("482913", "", 0, 0, 0, 0, 0, StripChoice.Role.EXTENSION, "Messages", Icons.Glyph.KEY))
        lay()
        kotlin.test.assertEquals(if (pad == null) PopKeys.Page.LETTERS else PopKeys.Page.PAD, dock.testKeys.page)
        save(name, dock)
    }

    @Test fun letters() = strip("letters", null)
    @Test fun numberPad() = strip("pad", PopKeys.Pad.NUMBER)

    @Test fun page() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        Extensions.reset(); Extensions.of(ctx).setEnabled(Manifest.PASSCODES, true)
        val a = Robolectric.buildActivity(SettingsActivity::class.java, Intent(ctx, SettingsActivity::class.java)).setup()
        a.get().setContent { VoicebarTheme { ExtensionPage(Manifest.PASSCODES) {} } }
        repeat(10) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100)) }
        save("page", a.get().window.decorView)
    }
}
