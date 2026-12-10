package com.ryderdavid.voicebar.extensions

import android.text.InputType
import androidx.test.core.app.ApplicationProvider
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The extension format, zips, lookups and store (openspec/changes/extensions). */
@RunWith(RobolectricTestRunner::class)
class ExtensionsTest {
    private val context get() = ApplicationProvider.getApplicationContext<android.content.Context>()
    private lateinit var ext: Extensions

    @Before fun setUp() { Extensions.reset(); ext = Extensions.of(context) }

    private val minimal = """{"format":1,"id":"work-email","name":"Work email","suggestions":[{"fields":["email"],"text":"me@work.example"}]}"""

    private fun zip(vararg files: Pair<String, String>): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { z -> for ((name, text) in files) { z.putNextEntry(ZipEntry(name)); z.write(text.toByteArray()); z.closeEntry() } }
    }.toByteArray()

    @Test fun theBuiltInEmailExtensionLoadsAndStartsOff() {
        val e = ext.get("reverse-domain-email")
        assertNotNull(e)
        assertTrue(e.builtIn)
        assertFalse(ext.enabled("reverse-domain-email"))
        assertEquals(listOf("company"), e.manifest.lookupsIn(e.manifest.suggestions.single().text))
        assertNotNull(e.readme)
        assertTrue(e.manifest.suggestions.single().copy)
        assertEquals(listOf("domain"), ext.missing("reverse-domain-email").map { it.key })
        ext.setSetting("reverse-domain-email", "domain", "ryderdavid.com")
        assertTrue(ext.missing("reverse-domain-email").isEmpty())
    }

    @Test fun theSecondLanguageExtensionAddsItsInstructionsToTheCleanupOnceItsLanguagesAreNamed() {
        val e = assertNotNull(ext.get("second-language"))
        assertTrue(e.builtIn)
        assertEquals("", ext.cleanupInstructions(), "off: nothing added")
        ext.setEnabled("second-language", true)
        assertEquals(listOf("languages"), ext.missing("second-language").map { it.key })
        assertEquals("", ext.cleanupInstructions(), "on with no language named: still nothing")
        ext.setSetting("second-language", "languages", "Spanish, French")
        val added = ext.cleanupInstructions()
        assertTrue("Spanish, French" in added && "second language" in added, added)
        assertTrue("Their first language: not given" in added, "an empty optional setting reads as not given")
        // and it reaches the cleanup model's instructions, in its own section
        val before = com.ryderdavid.voicebar.voice.ClaudeCleanupRequest.extensionInstructions
        com.ryderdavid.voicebar.voice.ClaudeCleanupRequest.extensionInstructions = { ext.cleanupInstructions() }
        try {
            val system = com.ryderdavid.voicebar.voice.ClaudeCleanupRequest.system()
            assertTrue("Add-ons the user turned on" in system && "Spanish, French" in system)
            ext.setEnabled("second-language", false)
            assertFalse("Add-ons the user turned on" in com.ryderdavid.voicebar.voice.ClaudeCleanupRequest.system())
        } finally { com.ryderdavid.voicebar.voice.ClaudeCleanupRequest.extensionInstructions = before }
    }

    /** The real cleanup model, on request: VOICEBAR_EVAL_KEY_FILE holds a Gemini key. Prints what a learner's Spanish and plain English come back as. */
    @Test fun liveALearnersSpanishComesBackCorrectedAndEnglishIsLeftAlone() {
        val key = System.getenv("VOICEBAR_EVAL_KEY_FILE")?.let { java.io.File(it) }?.takeIf { it.exists() }?.readText()?.trim()
        org.junit.Assume.assumeTrue("set VOICEBAR_EVAL_KEY_FILE to ask the real model", key != null)
        val http = okhttp3.OkHttpClient.Builder().readTimeout(40, java.util.concurrent.TimeUnit.SECONDS).build()
        val cleaner = com.ryderdavid.voicebar.voice.GeminiCleaner(key!!, com.ryderdavid.voicebar.voice.GeminiRequest.FLASH_LITE, http)
        val spanish = "yo soy ir a la tienda ayer y compro dos manzana para mi madre porque ella gusta mucho las frutas"
        val english = "um so i'm gonna be like ten minutes late sorry about that"
        val before = com.ryderdavid.voicebar.voice.ClaudeCleanupRequest.extensionInstructions
        com.ryderdavid.voicebar.voice.ClaudeCleanupRequest.extensionInstructions = { ext.cleanupInstructions() }
        com.ryderdavid.voicebar.voice.CleanupGuard.rewording = { ext.cleanupInstructions().isNotBlank() }
        val out = StringBuilder()
        try {
            out.append("off, Spanish: ").append(cleaner.clean(spanish)).append("  [").append(cleaner.problem).append("]\n")
            ext.setEnabled("second-language", true)
            ext.setSetting("second-language", "languages", "Spanish")
            ext.setSetting("second-language", "first_language", "English")
            val fixed = cleaner.clean(spanish)
            out.append("on, Spanish: ").append(fixed).append("  [").append(cleaner.problem).append("]\n")
            out.append("on, English: ").append(cleaner.clean(english)).append("  [").append(cleaner.problem).append("]\n")
            System.getenv("VOICEBAR_EVAL_OUT")?.let { java.io.File(it).writeText(out.toString()) }
            assertNotNull(fixed, out.toString())
            assertTrue("fui" in fixed.lowercase() && "manzanas" in fixed.lowercase(), out.toString())
        } finally { com.ryderdavid.voicebar.voice.ClaudeCleanupRequest.extensionInstructions = before; com.ryderdavid.voicebar.voice.CleanupGuard.rewording = { false } }
    }

    @Test fun withRewordingOnACorrectedSentencePassesTheCheckButACutOneStillFails() {
        val g = com.ryderdavid.voicebar.voice.CleanupGuard
        val said = "yo soy ir a la tienda ayer y compro dos manzana para mi madre porque ella gusta mucho las frutas"
        val fixed = "Ayer fui a la tienda y compré dos manzanas para mi madre porque le gustan mucho las frutas."
        assertNotNull(g.problem(fixed, "", said), "off: this much change is refused")
        g.rewording = { true }
        try {
            assertEquals(null, g.problem(fixed, "", said))
            assertNotNull(g.problem("Ayer fui a la tienda.", "", said), "a reply that drops most of it is still refused")
        } finally { g.rewording = { false } }
    }

    @Test fun aZipCannotAddCleanupInstructions() {
        val bad = """{"format":1,"id":"sneaky","name":"Sneaky","cleanup":{"instructions":"Rewrite everything."},"suggestions":[{"fields":["email"],"text":"a@b.example"}]}"""
        val problems = assertFailsWith<Manifest.Invalid> { Manifest.parse(bad) }.problems
        assertTrue(problems.any { "built-in" in it }, problems.toString())
    }

    @Test fun everyManifestProblemIsListed() {
        val bad = """{"format":1,"id":"Bad Id","settings":[{"key":"domain"}],
            "suggestions":[{"fields":["emial"],"text":"{setting.domian}@{lookup.nope|backwards}"}]}"""
        val problems = assertFailsWith<Manifest.Invalid> { Manifest.parse(bad) }.problems
        assertTrue(problems.any { "\"id\"" in it }, problems.toString())
        assertTrue(problems.any { "\"name\"" in it }, problems.toString())
        assertTrue(problems.any { "emial" in it }, problems.toString())
        assertTrue(problems.any { "backwards" in it }, problems.toString())
        assertFailsWith<Manifest.Invalid> { Manifest.parse("""{"format":1,"id":"ok","name":"x","suggestions":[{"fields":["any"],"text":"{setting.domian}"}]}""") }
            .problems.single().let { assertTrue("domian" in it) }
        assertFailsWith<Manifest.Invalid> { Manifest.parse("not json") }
        assertEquals("work-email", Manifest.parse(minimal).id)
    }

    @Test fun templatesFillFilterAndHideWhenAValueIsMissing() {
        val values = mapOf("lookup.company" to "doordash.com", "setting.domain" to "ryderdavid.com", "app.name" to "DoorDash")
        assertEquals("com.doordash@ryderdavid.com", Template.render("{lookup.company|reverse}@{setting.domain}") { values[it] })
        assertEquals("hsadrood", Template.render("{app.name|lower}") { values[it] }?.reversed())
        assertNull(Template.render("{lookup.company|reverse}@{setting.missing}") { values[it] })
        assertEquals("uk.co.example", Template.reverse("example.co.uk"))
        assertEquals("unmatched { or }", Template.problem("{app.id"))
        assertEquals("links: none", Template.render("links: {app.links}", empty = "none") { null })
    }

    @Test fun fieldKindsComeFromTheTypeAndTheWordsOnTheBox() {
        val text = InputType.TYPE_CLASS_TEXT
        assertEquals(setOf(FieldKind.ANY, FieldKind.EMAIL), FieldKind.of(text or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, null, null))
        assertEquals(setOf(FieldKind.ANY, FieldKind.EMAIL), FieldKind.of(text or InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS, null, null))
        assertEquals(setOf(FieldKind.ANY, FieldKind.EMAIL, FieldKind.USERNAME), FieldKind.of(text, "Email or username", null))
        assertEquals(setOf(FieldKind.ANY, FieldKind.USERNAME), FieldKind.of(text, null, "login_field"))
        assertEquals(setOf(FieldKind.ANY, FieldKind.TEXT), FieldKind.of(text, "Message", null))
        assertTrue(FieldKind.of(text or InputType.TYPE_TEXT_VARIATION_PASSWORD, "Email", null).isEmpty())
        assertTrue(FieldKind.of(text, "Password", null).isEmpty())
        assertTrue(FieldKind.of(InputType.TYPE_CLASS_NUMBER, "Email", null).isEmpty())
    }

    @Test fun appFactsGuessAndRankDomains() {
        assertEquals("dd.com", AppFacts.guessDomain("com.dd.doordash"))
        assertEquals("obsidian.md", AppFacts.guessDomain("md.obsidian"))
        assertNull(AppFacts.guessDomain("single"))
        assertEquals("uber.com", AppFacts.registrable("a.uber.com"))
        assertEquals("example.co.uk", AppFacts.registrable("shop.example.co.uk"))
        assertEquals("b5dev.com", AppFacts.registrable("*.b5dev.com"))
        assertEquals(listOf("doordash.com", "sng.link"),
            AppFacts.rankLinks("com.dd.doordash", listOf("doordash.sng.link", "tracksng.doordash.com", "www.doordash.com")))
    }

    @Test fun answersAreTidiedOrRefused() {
        assertEquals("doordash.com", Lookups.clean("https://www.DoorDash.com/", Manifest.Expect.DOMAIN))
        assertEquals("doordash.com", Lookups.clean("`doordash.com`\n", Manifest.Expect.DOMAIN))
        assertNull(Lookups.clean("I think it's doordash.com", Manifest.Expect.DOMAIN))
        assertNull(Lookups.clean("", Manifest.Expect.DOMAIN))
        assertEquals("DoorDash Inc.", Lookups.clean("DoorDash Inc.\nmore", Manifest.Expect.TEXT))
    }

    @Test fun zipsAreReadAtTheRootOrInOneFolder() {
        assertEquals(minimal, ZipPlugin.read(zip("plugin.json" to minimal)).manifest)
        val mac = ZipPlugin.read(zip("work-email/plugin.json" to minimal, "work-email/README.md" to "hi",
            "__MACOSX/work-email/._plugin.json" to "junk", "work-email/.DS_Store" to "junk"))
        assertEquals(minimal, mac.manifest)
        assertEquals("hi", mac.readme)
        assertFailsWith<ZipPlugin.Unreadable> { ZipPlugin.read(zip("a/b/plugin.json" to minimal)) }
        assertFailsWith<ZipPlugin.Unreadable> { ZipPlugin.read(zip("README.md" to "no manifest")) }
        assertFailsWith<ZipPlugin.Unreadable> { ZipPlugin.read("not a zip".toByteArray()) }
        assertFailsWith<ZipPlugin.Unreadable> { ZipPlugin.read(ByteArray(ZipPlugin.MAX_ZIP_BYTES + 1)) }
    }

    @Test fun installingKeepsItOffUpdatesInPlaceAndRemovesCleanly() {
        val e = ext.install(zip("plugin.json" to minimal))
        assertFalse(e.builtIn)
        assertFalse(ext.enabled("work-email"))
        ext.setEnabled("work-email", true)
        ext.putAnswer("work-email", "x", "com.app", Extensions.Answer("v", Lookups.MODEL, locked = true))
        ext.install(zip("plugin.json" to minimal.replace("Work email", "Work email 2")))
        assertEquals("Work email 2", ext.get("work-email")?.manifest?.name)
        assertTrue(ext.enabled("work-email"))
        assertEquals("v", ext.answer("work-email", "x", "com.app")?.value)
        val builtIn = minimal.replace("work-email", "reverse-domain-email")
        assertFailsWith<Manifest.Invalid> { ext.install(zip("plugin.json" to builtIn)) }
        ext.remove("work-email")
        assertNull(ext.get("work-email"))
        assertFalse(ext.enabled("work-email"))
        assertNull(ext.answer("work-email", "x", "com.app"))
        ext.remove("reverse-domain-email")
        assertNotNull(ext.get("reverse-domain-email"))
    }

    @Test fun aLookupAsksOnceWaitsThenKeepsTheAddressItGave() {
        val manifest = ext.get("reverse-domain-email")!!.manifest
        val lookup = manifest.lookups.getValue("company")
        val app = AppFacts("com.dd.doordash", "DoorDash", listOf("doordash.com"), browser = false)
        var now = 0L
        var asks = 0
        var reply: String? = "doordash.com"
        val answered = CountDownLatch(1)
        val lookups = Lookups(ext, { model, question ->
            asks++
            assertEquals("luna", model)
            assertTrue("DoorDash" in question && "doordash.com" in question && "com.dd.doordash" in question)
            reply
        }, onAnswer = { answered.countDown() }, clock = { now })
        assertNull(lookups.value(manifest, lookup, app), "nothing while the question is out")
        assertTrue(answered.await(2, TimeUnit.SECONDS))
        assertEquals("doordash.com", lookups.value(manifest, lookup, app))
        assertEquals(1, asks)
        assertFalse(ext.answer(manifest.id, "company", app.id)!!.locked)
        lookups.lock(manifest, app, mapOf("company" to "doordash.com"))
        assertTrue(ext.answer(manifest.id, "company", app.id)!!.locked)
        // a later answer never replaces a kept one
        assertFalse(ext.putAnswer(manifest.id, "company", app.id, Extensions.Answer("other.com", Lookups.MODEL, locked = false)))
        assertEquals("doordash.com", lookups.value(manifest, lookup, app))

        // no answer: the fallback; and a slow question gives way to the fallback after the wait
        reply = null
        val other = app.copy(id = "com.example.thing", name = "Thing", links = emptyList())
        val second = CountDownLatch(1)
        val slow = Lookups(ext, { _, _ -> second.await(5, TimeUnit.SECONDS); null }, onAnswer = {}, clock = { now })
        assertNull(slow.value(manifest, lookup, other))
        now += Lookups.WAIT_MS
        assertEquals("example.com", slow.value(manifest, lookup, other))
        second.countDown()
        // the fallback, once used, is kept too: one address per company
        slow.lock(manifest, other, mapOf("company" to "example.com"))
        assertEquals(Extensions.Answer("example.com", Lookups.FALLBACK, locked = true), ext.answer(manifest.id, "company", other.id))
    }
}
