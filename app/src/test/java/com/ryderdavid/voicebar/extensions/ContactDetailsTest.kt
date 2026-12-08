package com.ryderdavid.voicebar.extensions

import android.provider.ContactsContract
import android.text.InputType
import androidx.test.core.app.ApplicationProvider
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** voicebar-3629: the Contact details extension, contact field kinds and the contact card import. */
@RunWith(RobolectricTestRunner::class)
class ContactDetailsTest {
    private val context get() = ApplicationProvider.getApplicationContext<android.content.Context>()
    private lateinit var ext: Extensions
    private val id = "contact-details"
    private val text = InputType.TYPE_CLASS_TEXT

    @Before fun setUp() { Extensions.reset(); ext = Extensions.of(context) }

    @Test fun theBuiltInLoadsWithOptionalSettingsFromTheCard() {
        val e = assertNotNull(ext.get(id))
        assertTrue(e.builtIn)
        assertFalse(ext.enabled(id))
        assertNotNull(e.readme)
        assertEquals(listOf("full_name", "first_name", "last_name", "email", "phone", "street", "city", "region", "postal_code", "country"),
            e.manifest.settings.map { it.key })
        assertTrue(e.manifest.settings.all { it.optional && it.from in ContactCard.FIELDS })
        assertTrue(e.manifest.lookups.isEmpty(), "no model lookups")
        assertTrue(ext.missing(id).isEmpty(), "nothing is required")
        assertTrue(ext.blank(id), "but with nothing filled in it asks to be set up")
        assertEquals(3, ext.fillFromCard(id, mapOf("name" to "Ryder Cobean", "email" to "me@example.com", "city" to "Oakland", "unknown" to "x")))
        assertEquals("Ryder Cobean", ext.setting(id, "full_name"))
        assertEquals("Oakland", ext.setting(id, "city"))
        assertFalse(ext.blank(id))
        // the email extension's required domain still counts as needed
        assertEquals(listOf("domain"), ext.missing("reverse-domain-email").map { it.key })
    }

    @Test fun contactFieldKinds() {
        fun kinds(type: Int, hint: String? = null, name: String? = null) = FieldKind.of(type, hint, name) - FieldKind.ANY
        assertEquals(setOf(FieldKind.NAME), kinds(text or InputType.TYPE_TEXT_VARIATION_PERSON_NAME))
        assertEquals(setOf(FieldKind.NAME), kinds(text, "Full name"))
        assertEquals(setOf(FieldKind.NAME), kinds(text, "Name"))
        assertEquals(setOf(FieldKind.GIVEN_NAME), kinds(text or InputType.TYPE_TEXT_VARIATION_PERSON_NAME, "First name"))
        assertEquals(setOf(FieldKind.GIVEN_NAME), kinds(text, null, "first_name"))
        assertEquals(setOf(FieldKind.FAMILY_NAME), kinds(text, null, "lastName"))
        assertEquals(setOf(FieldKind.FAMILY_NAME), kinds(text, "Surname"))
        assertEquals(setOf(FieldKind.USERNAME), kinds(text, "Username"), "a user name isn't a person's name")
        assertEquals(setOf(FieldKind.TEXT), kinds(text, "Company name"))
        assertEquals(setOf(FieldKind.TEXT), kinds(text, "Cardholder name"))
        assertEquals(setOf(FieldKind.EMAIL), kinds(text, "Email address"), "an email address isn't a street address")
        assertEquals(setOf(FieldKind.PHONE), kinds(InputType.TYPE_CLASS_PHONE))
        assertEquals(setOf(FieldKind.PHONE), kinds(text, "Mobile number"))
        assertEquals(setOf(FieldKind.POSTAL_CODE), kinds(InputType.TYPE_CLASS_NUMBER, "ZIP code"))
        assertTrue(FieldKind.of(InputType.TYPE_CLASS_NUMBER, "Amount", null).isEmpty())
        assertEquals(setOf(FieldKind.STREET), kinds(text or InputType.TYPE_TEXT_VARIATION_POSTAL_ADDRESS))
        assertEquals(setOf(FieldKind.STREET), kinds(text, "Street address"))
        assertEquals(setOf(FieldKind.STREET), kinds(text, null, "address_line1"))
        assertEquals(setOf(FieldKind.CITY), kinds(text or InputType.TYPE_TEXT_VARIATION_POSTAL_ADDRESS, "City"))
        assertEquals(setOf(FieldKind.REGION), kinds(text, "State"))
        assertEquals(setOf(FieldKind.REGION), kinds(text, "Province"))
        assertEquals(setOf(FieldKind.POSTAL_CODE), kinds(text, "Postal code"))
        assertEquals(setOf(FieldKind.COUNTRY), kinds(text, "Country"))
        assertEquals(setOf(FieldKind.TEXT), kinds(text, "Message"))
        // the email extension's boxes are as before
        assertEquals(setOf(FieldKind.EMAIL, FieldKind.USERNAME), kinds(text, "Email or username"))
        assertEquals(setOf(FieldKind.USERNAME), kinds(text, null, "login_field"))
        assertTrue(FieldKind.of(InputType.TYPE_CLASS_PHONE, "PIN", null).isEmpty())
    }

    @Test fun theCardsBasicPartsAreRead() {
        fun row(type: String, vararg data: Pair<String, String?>, primary: Boolean = false) =
            mapOf(ContactsContract.Data.MIMETYPE to type, ContactsContract.Data.IS_PRIMARY to if (primary) "1" else "0") + data
        val card = ContactCard.fromRows(listOf(
            row(ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE, "data1" to "Ryder  Cobean", "data2" to "Ryder", "data3" to "Cobean"),
            row(ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE, "data1" to "old@example.com"),
            row(ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE, "data1" to "me@example.com", primary = true),
            row(ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE, "data1" to "+1 555 010 0199"),
            row(ContactsContract.CommonDataKinds.StructuredPostal.CONTENT_ITEM_TYPE, "data4" to "1 Main St", "data7" to "Oakland",
                "data8" to "CA", "data9" to "94607", "data10" to "United States"),
            row("vnd.android.cursor.item/note", "data1" to "not read"),
        ))
        assertEquals(mapOf("name" to "Ryder Cobean", "given_name" to "Ryder", "family_name" to "Cobean", "email" to "me@example.com",
            "phone" to "+1 555 010 0199", "street" to "1 Main St", "city" to "Oakland", "region" to "CA", "postal_code" to "94607",
            "country" to "United States"), card)
        // a whole name alone still gives first and last
        val bare = ContactCard.fromRows(listOf(row(ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE, "data1" to "Ada King Lovelace")))
        assertEquals("Ada", bare["given_name"]); assertEquals("Lovelace", bare["family_name"])
    }

    @Test fun offersEachSetDetailInItsBoxAndInBrowsers() {
        ext.setEnabled(id, true)
        ext.fillFromCard(id, mapOf("name" to "Ryder Cobean", "email" to "me@example.com", "phone" to "+1 555 010 0199"))
        val offers = Offers(ext, Lookups(ext, { _, _ -> null }, onAnswer = {}))
        val app = AppFacts("com.example.shop", "Shop", emptyList(), browser = false)
        fun field(kinds: Set<FieldKind>, before: String = "", a: AppFacts = app) = offers.of(Offers.Field(a, kinds + FieldKind.ANY, before, ""))
        assertEquals(listOf("Ryder Cobean"), field(setOf(FieldKind.NAME)).map { it.text })
        assertEquals(listOf("me@example.com"), field(setOf(FieldKind.EMAIL), "m").map { it.text })
        assertTrue(field(setOf(FieldKind.EMAIL), "x").isEmpty(), "not once what's typed differs")
        assertTrue(field(setOf(FieldKind.CITY)).isEmpty(), "an empty detail is never offered")
        assertTrue(field(setOf(FieldKind.TEXT)).isEmpty())
        // a browser gets settings-only suggestions, never the app-based email address
        ext.setEnabled("reverse-domain-email", true)
        ext.setSetting("reverse-domain-email", "domain", "ryderdavid.com")
        val chrome = AppFacts("com.android.chrome", "Chrome", emptyList(), browser = true)
        assertEquals(listOf("me@example.com"), field(setOf(FieldKind.EMAIL), a = chrome).map { it.text })
    }

    @Test fun aSiteInABrowserGetsItsOwnAddressBeforeTheContactCard() {
        ext.setEnabled(id, true)
        ext.fillFromCard(id, mapOf("email" to "me@example.com"))
        ext.setEnabled("reverse-domain-email", true)
        ext.setSetting("reverse-domain-email", "domain", "ryderdavid.com")
        val offers = Offers(ext, Lookups(ext, { _, _ -> null }, onAnswer = {}))
        val site = AppFacts.site("www.theverge.com")!!
        assertEquals("com.theverge", site.id)
        // the company lookup has its answer (it comes asynchronously the first time, kept per site after)
        ext.putAnswer("reverse-domain-email", "company", site.id, Extensions.Answer("theverge.com", Lookups.FALLBACK, locked = true))
        assertEquals(
            listOf("com.theverge@ryderdavid.com", "me@example.com"),
            offers.of(Offers.Field(site, setOf(FieldKind.EMAIL, FieldKind.ANY), "", "")).map { it.text },
        )
        assertEquals("shop.example.co.uk".let { AppFacts.site(it)!!.name }, "example.co.uk")
        assertEquals(null, AppFacts.site("localhost"))
    }

    @Test fun aBadFromIsRefused() {
        val bad = """{"format":1,"id":"x-card","name":"x","settings":[{"key":"nick","from":"nickname"}],"suggestions":[{"fields":["name"],"text":"{setting.nick}"}]}"""
        val problems = assertFailsWith<Manifest.Invalid> { Manifest.parse(bad) }.problems
        assertTrue(problems.single().contains("\"from\""), problems.toString())
    }
}
