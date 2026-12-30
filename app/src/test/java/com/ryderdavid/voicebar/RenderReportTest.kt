package com.ryderdavid.voicebar

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import com.ryderdavid.voicebar.report.Redactor
import com.ryderdavid.voicebar.report.ReportActivity
import com.ryderdavid.voicebar.report.ReportSheet
import com.ryderdavid.voicebar.updates.Release
import com.ryderdavid.voicebar.updates.UpdateSheet
import com.ryderdavid.voicebar.updates.Updater
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Duration
import kotlin.test.Test

/** Not a check: the report and update sheets, into app/build/previews/report/. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h700dp-port-xhdpi")
class RenderReportTest {
    private fun shot(name: String, content: @Composable () -> Unit) {
        val controller = Robolectric.buildActivity(ReportActivity::class.java).setup()
        val activity: ComponentActivity = controller.get()
        activity.setContent { VoicebarTheme(content = content) }
        repeat(12) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100)) }
        val root = activity.window.decorView
        val bmp = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bmp))
        File("build/previews/report").apply { mkdirs() }.let { File(it, "$name.png") }.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        controller.pause().stop().destroy()
    }

    private val facts = "Voicebar 1.10.162 (312) · Android 17 (API 37) · Phone samsung SM-F976U1 · Screen 411 × 960 dp"
    private val release = Release("1.10.162", "The space bar keeps up again after a long dictation.")

    private fun all(mode: String) {
        shot("report-empty-$mode") { ReportSheet(true, facts, { it }, {}, {}) }
        shot("report-$mode") { ReportSheet(true, facts, { Redactor.redact(it) }, {}, {}, start = "Dictating my address, 742 Evergreen Terrace, puts the number at the end. Mail jo@example.com to see it.") }
        shot("report-browser-$mode") { ReportSheet(false, facts, { it }, {}, {}, start = "Space lags after a long dictation") }
        shot("update-$mode") { UpdateSheet(Updater.State.Ready(release), "1.10.161", {}, {}, {}) }
        shot("update-loading-$mode") { UpdateSheet(Updater.State.Loading(release, 0.42f), "1.10.161", {}, {}, {}) }
        shot("update-failed-$mode") { UpdateSheet(Updater.State.Failed(release), "1.10.161", {}, {}, {}) }
    }

    /** A short screen, as with the keyboard open: the button is still there. */
    @Config(qualifiers = "w411dp-h380dp-port-night-xhdpi")
    @Test fun short() = shot("report-short") { ReportSheet(true, facts, { Redactor.redact(it) }, {}, {}, start = "Mail jo@example.com. " + "It types the wrong word again and again. ".repeat(12)) }

    @Test fun light() = all("light")
    @Config(qualifiers = "+night") @Test fun dark() = all("dark")
}
