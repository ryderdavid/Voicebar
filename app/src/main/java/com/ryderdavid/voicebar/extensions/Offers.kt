package com.ryderdavid.voicebar.extensions

/**
 * What the enabled extensions offer for the box being typed in: each suggestion whose field kinds
 * match, all of whose names have values, and that what's before the cursor is the start of.
 */
class Offers(private val extensions: Extensions, private val lookups: Lookups) {
    /** One suggestion, with the lookup values it used (locked when it goes in). */
    data class Offer(val text: String, val extension: Manifest, val app: AppFacts, val used: Map<String, String>, val copy: Boolean = false, val specific: Boolean = false)

    data class Field(val app: AppFacts, val kinds: Set<FieldKind>, val before: String, val after: String)

    fun of(field: Field): List<Offer> {
        if (field.kinds.isEmpty() || field.after.isNotEmpty() || field.before.length > MAX_TYPED) return emptyList()
        val offers = mutableListOf<Offer>()
        for (entry in extensions.active()) {
            val ext = entry.manifest
            for (s in ext.suggestions) {
                if (s.fields.none { it in field.kinds }) continue
                // in a browser the app isn't the site: nothing that depends on the app (settings alone are fine)
                if (field.app.browser && Template.names(s.text).any { n -> !n.startsWith("setting.") }) continue
                // everything but the lookups first: an unset setting means no question goes out at all
                if (Template.names(s.text).any { n -> !n.startsWith("lookup.") && plain(ext, n, field.app).isNullOrBlank() }) continue
                val used = HashMap<String, String>()
                val text = Template.render(s.text) { name ->
                    when {
                        name.startsWith("lookup.") -> {
                            val l = ext.lookups[name.removePrefix("lookup.")] ?: return@render null
                            lookups.value(ext, l, field.app)?.also { used[l.name] = it }
                        }
                        else -> plain(ext, name, field.app)
                    }
                } ?: continue
                if (!text.startsWith(field.before, ignoreCase = true) || text.length == field.before.length) continue
                offers += Offer(text, ext, field.app, used, s.copy, specific = Template.names(s.text).any { !it.startsWith("setting.") })
            }
        }
        // what is made for this app or site comes before the plain contact card
        return offers.distinctBy { it.text }.sortedBy { if (it.specific) 0 else 1 }.take(3)
    }

    private fun plain(ext: Manifest, name: String, app: AppFacts): String? =
        if (name.startsWith("setting.")) extensions.setting(ext.id, name.removePrefix("setting.")) else app.value(name)

    /** [offer] went into a field. */
    fun used(offer: Offer) = lookups.lock(offer.extension, offer.app, offer.used)

    companion object {
        /** Past this many characters typed, the box isn't waiting for an address. */
        const val MAX_TYPED = 80
    }
}
