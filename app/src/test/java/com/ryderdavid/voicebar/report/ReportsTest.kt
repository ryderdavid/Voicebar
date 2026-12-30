package com.ryderdavid.voicebar.report

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.ryderdavid.voicebar.Backup
import com.ryderdavid.voicebar.voice.Secrets
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class ReportsTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val mac = MockWebServer()

    @Before fun setUp() { Secrets.allowPlaintextForTests = true; mac.start() }
    @After fun tearDown() { mac.shutdown(); Secrets.allowPlaintextForTests = false }

    private fun connected() {
        Secrets.put(context, Secrets.REPORTS, JSONObject().put("address", mac.url("/").toString().trimEnd('/')).put("secret", "secret").toString())
    }

    private fun wait(text: String, id: String = "0f0e0d0c-0b0a-4908-8706-050403020100") =
        File(File(context.noBackupFilesDir, "reports").apply { mkdirs() }, "$id.json").writeText(JSONObject().put("id", id).put("text", text).toString())

    @Test fun aReportWaitsUntilTheMacHasTakenIt() {
        connected()
        wait("Space lags")
        mac.enqueue(MockResponse().setResponseCode(502))
        assertFalse(Reports.sendAll(context))
        assertEquals(1, Reports.waiting(context).size, "kept")
        mac.enqueue(MockResponse().setResponseCode(202))
        assertTrue(Reports.sendAll(context))
        assertEquals(0, Reports.waiting(context).size)
        mac.takeRequest()
        val sent = mac.takeRequest()
        val body = sent.body.readUtf8()
        assertEquals("/report", sent.path)
        assertEquals("Space lags", JSONObject(body).getString("text"))
        assertEquals(Reports.signature("secret", sent.getHeader("X-Voicebar-Time")!!, body), sent.getHeader("X-Voicebar-Signature"))
    }

    @Test fun oneTheMacCantUseIsntSentForever() {
        connected()
        wait("x")
        mac.enqueue(MockResponse().setResponseCode(400))
        assertTrue(Reports.sendAll(context))
        assertEquals(0, Reports.waiting(context).size)
        assertTrue(File(context.noBackupFilesDir, "reports").list()!!.single().endsWith(".refused"), "but not thrown away")
    }

    /** The example in tools/autofix/tests/test_server.py. */
    @Test fun theSignatureIsTheOneTheMacChecks() =
        assertEquals("efcabe126158887775caa64ceba35b9734f7839cae75b3517440dc283bee13a4", Reports.signature("secret", "1700000000", "{\"a\":1}"))

    @Test fun theConnectionFileIsTakenInOnceAndRemoved() {
        val file = File(context.getExternalFilesDir(null), Reports.CONNECT_FILE)
        file.writeText("""{"address": "https://mac.example.net:8443/", "secret": "abc"}""")
        assertFalse(Reports.connected(context))
        Reports.connect(context)
        assertTrue(Reports.connected(context))
        assertEquals("https://mac.example.net:8443", Reports.address(context))
        assertFalse(file.exists())
    }

    @Test fun aRestoredSettingsFileCantSendReportsElsewhere() {
        connected()
        val before = Reports.address(context)
        val settings = JSONObject(Backup.export(context))
        assertFalse(settings.toString().contains(before!!), "nor is the address in one")
        val prefs = settings.keys().asSequence().map { settings.opt(it) }.filterIsInstance<JSONObject>().toList()
        for (o in prefs + settings) for (name in listOf("report_address", "reports_secret", "secret_reports_secret")) o.put(name, "https://elsewhere.example.net")
        runCatching { Backup.import(context, settings.toString()) }
        assertEquals(before, Reports.address(context))
    }

    @Test fun anAddressWithoutEncryptionIsRefused() {
        File(context.getExternalFilesDir(null), Reports.CONNECT_FILE).writeText("""{"address": "http://mac.example.net", "secret": "abc"}""")
        Reports.connect(context)
        assertFalse(Reports.connected(context))
    }

    @Test fun withoutAMacTheBrowserGetsTheText() {
        val uri = Reports.browser(context, "Space lags\nafter a while").data!!
        assertEquals("/ryderdavid/Voicebar/issues/new", uri.path)
        assertEquals("Space lags", uri.getQueryParameter("title"))
        assertTrue(uri.getQueryParameter("body")!!.startsWith("Space lags\nafter a while\n\n- Voicebar: "))
    }

    private fun title(text: String) = Reports.browser(context, text).data!!.getQueryParameter("title")!!

    @Test fun aLongFirstLineEndsAtAWholeWordInTheTitle() {
        val line = "The number row disappears whenever the phone is unfolded while a message is being written in landscape"
        assertEquals("The number row disappears whenever the phone is unfolded while a message is…", title("$line\nEvery time"))
        assertTrue(Reports.browser(context, line).data!!.getQueryParameter("body")!!.startsWith("$line\n\n"), "the body keeps all of it")
    }

    @Test fun aTitleIsShortenedOnlyWhenItHasTo() {
        val fits = "a".repeat(39) + " " + "b".repeat(40)
        assertEquals(fits, title(fits))
        assertEquals(fits, title("$fits  \nmore"), "spaces at the end don't count")
        val wordEndsAtTheLimit = "a".repeat(39) + " " + "b".repeat(39)
        assertEquals("$wordEndsAtTheLimit…", title("$wordEndsAtTheLimit more"))
        assertEquals("a".repeat(39) + "…", title("$fits" + "b"))
    }

    @Test fun noPunctuationIsLeftBeforeTheEllipsis() =
        assertEquals("a".repeat(60) + "…", title("a".repeat(60) + ", " + "b".repeat(30)))

    @Test fun aLineWithoutSpacesIsCutBetweenCharacters() {
        assertEquals("a".repeat(79) + "…", title("a".repeat(100)))
        assertEquals("a".repeat(78) + "…", title("a".repeat(78) + "\uD83D\uDE00".repeat(5)), "not half an emoji")
    }

    @Test fun theFactsSayNothingAboutThePerson() = assertEquals(setOf("Voicebar", "Android", "Phone", "Screen"), Reports.facts(context).keys)
}
