package com.ryderdavid.voicebar.extensions

/**
 * The extensions' template language: text with `{name}` or `{name|filter|filter}`. If any name is
 * empty or unknown the whole result is null, so an unset setting hides the suggestion.
 */
object Template {
    val APP_NAMES = setOf("app.id", "app.name", "app.links", "app.guess")
    val FILTERS = setOf("reverse", "lower")
    private val SLOT = Regex("""\{([^{}]*)\}""")

    /** The names a template uses, in order. */
    fun names(template: String): List<String> = SLOT.findAll(template).map { it.groupValues[1].split('|')[0].trim() }.toList()

    /** What's wrong with the template's syntax, or null. */
    fun problem(template: String): String? {
        val stripped = SLOT.replace(template, "")
        if ('{' in stripped || '}' in stripped) return "unmatched { or }"
        for (m in SLOT.findAll(template)) {
            val parts = m.groupValues[1].split('|').map { it.trim() }
            if (parts[0].isEmpty()) return "empty {}"
            parts.drop(1).firstOrNull { it !in FILTERS }?.let { return "unknown filter \"$it\" (use ${FILTERS.joinToString()})" }
        }
        return null
    }

    /** The template filled in; null if a name has no value, unless [empty] is given to stand in for it. */
    fun render(template: String, empty: String? = null, values: (String) -> String?): String? {
        var missing = false
        val out = SLOT.replace(template) { m ->
            val parts = m.groupValues[1].split('|').map { it.trim() }
            var v = values(parts[0])?.takeIf { it.isNotBlank() } ?: empty ?: run { missing = true; "" }
            for (f in parts.drop(1)) v = when (f) {
                "reverse" -> reverse(v)
                "lower" -> v.lowercase()
                else -> v
            }
            v
        }
        return out.takeUnless { missing }
    }

    /** example.co.uk → uk.co.example */
    fun reverse(domain: String) = domain.split('.').filter { it.isNotEmpty() }.reversed().joinToString(".")
}
