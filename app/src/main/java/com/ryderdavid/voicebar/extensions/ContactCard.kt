package com.ryderdavid.voicebar.extensions

import android.content.Context
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Email
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.CommonDataKinds.StructuredName
import android.provider.ContactsContract.CommonDataKinds.StructuredPostal

/**
 * voicebar-3629: the phone owner's own contact card (the "Me" profile), read once when asked, for
 * settings marked `"from"`. Only these basic parts are read; nothing else in the address book is.
 */
object ContactCard {
    val FIELDS = listOf("name", "given_name", "family_name", "email", "phone", "street", "city", "region", "postal_code", "country")

    /** The card's basic parts, by [FIELDS] name; empty when there's no card (or no permission). */
    fun read(context: Context): Map<String, String> = runCatching {
        val uri = ContactsContract.Profile.CONTENT_URI.buildUpon()
            .appendEncodedPath(ContactsContract.Contacts.Data.CONTENT_DIRECTORY).build()
        val columns = arrayOf(ContactsContract.Data.MIMETYPE, ContactsContract.Data.IS_PRIMARY,
            "data1", "data2", "data3", "data4", "data7", "data8", "data9", "data10")
        val rows = mutableListOf<Map<String, String?>>()
        context.contentResolver.query(uri, columns, null, null, null)?.use { c ->
            while (c.moveToNext()) rows += columns.indices.associate { columns[it] to c.getString(it) }
        }
        fromRows(rows)
    }.getOrDefault(emptyMap())

    /** [rows]: the profile's data rows, column name to value. The primary email and phone win. */
    fun fromRows(rows: List<Map<String, String?>>): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        fun put(key: String, value: String?, over: Boolean = false) {
            val v = value?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
            if (v.isNotEmpty() && (over || key !in out)) out[key] = v
        }
        for (r in rows) {
            val primary = r[ContactsContract.Data.IS_PRIMARY] == "1"
            when (r[ContactsContract.Data.MIMETYPE]) {
                StructuredName.CONTENT_ITEM_TYPE -> {
                    put("name", r[StructuredName.DISPLAY_NAME])
                    put("given_name", r[StructuredName.GIVEN_NAME])
                    put("family_name", r[StructuredName.FAMILY_NAME])
                }
                Email.CONTENT_ITEM_TYPE -> put("email", r[Email.ADDRESS], primary)
                Phone.CONTENT_ITEM_TYPE -> put("phone", r[Phone.NUMBER], primary)
                StructuredPostal.CONTENT_ITEM_TYPE -> if ("street" !in out || primary) {
                    put("street", r[StructuredPostal.STREET], true)
                    put("city", r[StructuredPostal.CITY], true)
                    put("region", r[StructuredPostal.REGION], true)
                    put("postal_code", r[StructuredPostal.POSTCODE], true)
                    put("country", r[StructuredPostal.COUNTRY], true)
                }
            }
        }
        // a card with only a whole name still gives the first and last
        out["name"]?.let { n ->
            val parts = n.split(' ')
            if (parts.size >= 2) { put("given_name", parts.first()); put("family_name", parts.last()) }
        }
        return out
    }
}
