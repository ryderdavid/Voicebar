package com.ryderdavid.voicebar.report

import android.content.Context
import android.content.Intent
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.test.core.app.ApplicationProvider
import com.ryderdavid.voicebar.Backup
import com.ryderdavid.voicebar.R
import com.ryderdavid.voicebar.voice.Secrets
import org.json.JSONObject
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import java.io.File
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** GitHub issue #1: what is typed in the real sheet is there again after closing it, until it is sent. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h700dp-port-xhdpi")
class ReportDraftTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val text = "The space bar lags after a long dictation.\nMail jo@example.com"
    private val opened = mutableListOf<ActivityController<ReportActivity>>()

    @Before fun setUp() { Secrets.allowPlaintextForTests = true }
    @After fun tearDown() {
        opened.forEach { runCatching { it.close() } }
        idle() // Compose's dispatcher outlives a test, and stops for good if its queue is thrown away half done
        Secrets.allowPlaintextForTests = false
    }

    private fun idle() = repeat(12) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100)) }

    private fun open() = Robolectric.buildActivity(ReportActivity::class.java).setup().also { opened += it; idle() }

    /** What Android does with a sheet that has closed itself. */
    private fun ActivityController<ReportActivity>.closed() {
        idle()
        assertTrue(get().isFinishing, "closed")
        pause().stop().destroy()
        opened -= this
    }

    private fun View.root(): RootForTest? = this as? RootForTest
        ?: (this as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { g.getChildAt(it).root() } }

    private fun ActivityController<ReportActivity>.node(which: (SemanticsNode) -> Boolean): SemanticsNode {
        fun find(n: SemanticsNode): SemanticsNode? = if (which(n)) n else n.children.firstNotNullOfOrNull(::find)
        return find(get().window.decorView.root()!!.semanticsOwner.rootSemanticsNode)!!
    }

    private fun ActivityController<ReportActivity>.field() = node { SemanticsActions.SetText in it.config }
    private fun ActivityController<ReportActivity>.shown() = field().config[SemanticsProperties.EditableText].text
    private fun ActivityController<ReportActivity>.type(text: String) = apply {
        field().config[SemanticsActions.SetText].action!!(AnnotatedString(text)); idle()
    }

    private fun ActivityController<ReportActivity>.press(label: Int) {
        val name = context.getString(label)
        fun SemanticsNode.says(): Boolean = config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().contains(name) ||
            config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == name } || children.any { it.says() }
        // the innermost: the sheet and what is behind it can be tapped too
        node { n -> SemanticsActions.OnClick in n.config && n.says() && n.children.none { SemanticsActions.OnClick in it.config && it.says() } }
            .config[SemanticsActions.OnClick].action!!()
        idle()
    }

    private fun connect() = Secrets.put(context, Secrets.REPORTS,
        JSONObject().put("address", "https://localhost:1").put("secret", "secret").toString())

    @Test fun theTextIsThereAgainAfterTheX() {
        open().type(text).apply { press(R.string.tune_close) }.closed()
        assertEquals(text, open().shown(), "as typed, not as it would be published")
    }

    @Test fun andAfterBack() {
        open().type(text).apply { get().onBackPressedDispatcher.onBackPressed() }.closed()
        assertEquals(text, open().shown())
    }

    @Test fun andAfterATapOutside() {
        open().type(text).apply {
            node { SemanticsActions.OnClick in it.config }.config[SemanticsActions.OnClick].action!!() // the outermost: behind the sheet
        }.closed()
        assertEquals(text, open().shown())
    }

    @Test fun typingGoesOnAtTheEnd() {
        open().type(text).apply { press(R.string.tune_close) }.closed()
        assertEquals(TextRange(text.length), open().field().config[SemanticsProperties.TextSelectionRange])
    }

    @Test fun turningThePhoneKeepsTheText() {
        val sheet = open().type(text)
        sheet.recreate(); idle()
        assertEquals(text, sheet.shown())
        sheet.type("$text again").apply { press(R.string.tune_close) }.closed()
        assertEquals("$text again", open().shown())
    }

    @Test fun afterSendingTheSheetIsEmpty() {
        File(context.noBackupFilesDir, "reports").apply { mkdirs() }.resolve("draft.txt.part").writeText("cut short")
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        connect()
        open().type(text).apply { press(R.string.tune_close) }.closed()
        open().apply { press(R.string.report_send) }.closed()
        assertEquals(1, Reports.waiting(context).size, "sent")
        assertEquals("", open().shown())
        assertFalse(File(context.noBackupFilesDir, "reports").list()!!.any { it.startsWith("draft") }, "nothing is left behind")
    }

    @Test fun aWordFinishedOnTheWayOutDoesntBringItBack() {
        open().type(text).apply { press(R.string.report_open_github); type("$text.") }.closed()
        assertEquals("", open().shown())
    }

    @Test fun andAfterGoingOnInTheBrowser() {
        open().type(text).apply { press(R.string.report_open_github) }.closed()
        assertEquals(Intent.ACTION_VIEW, shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity.action)
        assertEquals("", open().shown())
    }

    @Test fun withoutABrowserTheTextStays() {
        shadowOf(RuntimeEnvironment.getApplication()).checkActivities(true)
        val sheet = open().type(text)
        sheet.press(R.string.report_open_github)
        assertFalse(sheet.get().isFinishing)
        sheet.press(R.string.tune_close)
        sheet.closed()
        assertEquals(text, open().shown())
    }

    @Test fun clearedByHandNothingIsKept() {
        open().type(text).apply { press(R.string.tune_close) }.closed()
        open().type("").apply { press(R.string.tune_close) }.closed()
        assertEquals("", open().shown())
    }

    @Test fun theDraftIsOnlyWhereBackupsDontLook() {
        open().type(text).apply { press(R.string.tune_close) }.closed()
        val marker = "space bar lags"
        val holding = File(context.applicationInfo.dataDir).walk().filter { it.isFile && marker in it.readText() }.toList()
        assertTrue(holding.isNotEmpty(), "kept")
        assertEquals(emptyList(), holding.filterNot { it.startsWith(context.noBackupFilesDir) })
        assertFalse(marker in Backup.export(context))
        assertNull(Reports.waiting(context).firstOrNull(), "and it isn't sent")
    }
}
