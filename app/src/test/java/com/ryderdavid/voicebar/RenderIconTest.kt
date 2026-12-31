package com.ryderdavid.voicebar

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.test.Test

/** Not a check: the launcher icon's layers as the app ships them. Writes app/build/previews/icon/. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "xxhdpi")
class RenderIconTest {
    @Test fun speechProviders() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val ids = com.ryderdavid.voicebar.voice.LiveSpeech.entries.map { it.icon } + ProviderIcons.ELEVENLABS
        val out = File("build/previews/icon").apply { mkdirs() }
        val bmp = Bitmap.createBitmap(ids.size * 96, 192, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val colors = listOf(0xFFE3E1EC.toInt(), 0xFF242632.toInt())
        colors.forEachIndexed { row, background ->
            val top = row * 96
            canvas.drawRect(0f, top.toFloat(), bmp.width.toFloat(), top + 96f,
                android.graphics.Paint().apply { color = background })
            ids.forEachIndexed { col, id ->
                val d = ctx.getDrawable(id)!!.mutate()
                d.setTint(colors[1 - row])
                val fish = id == R.drawable.ic_live_fish
                val w = if (fish) 90 else 48
                val h = if (fish) 39 else 48
                val left = col * 96 + (96 - w) / 2
                val y0 = top + (96 - h) / 2
                d.setBounds(left, y0, left + w, y0 + h)
                d.draw(canvas)
                val ink = (left until left + w).sumOf { x ->
                    (y0 until y0 + h).count { y -> bmp.getPixel(x, y) != background }
                }
                check(ink in 120..1800) { "Missing or solid provider mark: $id" }
            }
        }
        File(out, "speech.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun icon() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val out = File("build/previews/icon").apply { mkdirs() }
        for ((name, id) in listOf("foreground" to R.drawable.ic_launcher_foreground, "monochrome" to R.drawable.ic_launcher_monochrome)) {
            val d = ctx.getDrawable(id)!!
            val bmp = Bitmap.createBitmap(432, 432, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            c.drawColor(if (name == "foreground") ctx.getColor(R.color.launcher_background) else 0xFFE3E1EC.toInt())
            d.setBounds(0, 0, 432, 432)
            if (name == "monochrome") d.setTint(0xFF3A3F52.toInt())
            d.draw(c)
            File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
}
