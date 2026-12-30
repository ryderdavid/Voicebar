package com.ryderdavid.voicebar.report

/**
 * voicebar-e4q6: takes personal details out of a problem report before it leaves the phone, since the
 * issue it becomes is public. The rules are the Mac's too (tools/autofix/autofix/redact.py), and both are
 * tested on tools/autofix/tests/redaction_cases.json. The Mac also looks for what no rule can see (names).
 */
object Redactor {
    private val RULES = listOf(
        "[key]" to """\b(?:[spr]k[-_]|gh[pousr]_|github_pat_|xox[abprs]-|AIza|AKIA|tskey-|ops_|eyJ)[-_A-Za-z0-9.]{12,}""",
        "[link]" to """\b(?i:https?://|www\.)\S*[^\s.,;:!?)\]}"']""",
        "[email]" to """\b[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)*\.[A-Za-z]{2,}\b""",
        "[location]" to """(?<![\d.])-?\d{1,3}\.\d{4,}\s*,\s*-?\d{1,3}\.\d{4,}""",
        "[number]" to """\b[A-Z]{2}\d{2}(?: ?[A-Z0-9]{4}){3,7}(?: ?[A-Z0-9]{1,3})?\b""",
        "[number]" to """(?<![\d.])(?:\d[ -]?){12,18}\d(?![\d.]\d)""",
        "[number]" to """\b\d{3}-\d{2}-\d{4}\b""",
        "[ip]" to """(?<![\d.])(?:\d{1,3}\.){3}\d{1,3}(?![\d.]\d)""",
        "[phone]" to """(?<![\w.])(?:\+\d{1,3}[ .-]?)?\(?\d{3}\)?[ .-]?\d{3}[ .-]?\d{4}(?!\w)""",
        "[phone]" to """(?<![\w.])\+\d(?:[ ().-]?\d){7,14}(?!\w)""",
        "[phone]" to """(?<![\w.-])\d{3}-\d{4}(?![\w-])""",
        "[address]" to """\b\d{1,6}\s+(?:[NSEW]\.?\s+)?(?:[A-Z][\w'’.-]*\s+){1,4}""" +
            """(?:Street|St|Avenue|Ave|Road|Rd|Boulevard|Blvd|Lane|Ln|Drive|Dr|Court|Ct|Place|Pl|Way|Terrace|Ter|""" +
            """Circle|Cir|Parkway|Pkwy|Highway|Hwy|Trail|Trl|Loop)\b\.?(?:,?\s+(?:Apt|Unit|Suite|Ste|#)\.?\s*\w+)?""",
        // written or dictated without capitals: only the words that hardly mean anything else
        "[address]" to """\b\d{1,6}\s+(?i:(?:[nsew]\.?\s+)?(?:[a-z][\w'’.-]*\s+){1,3}""" +
            """(?:street|st|avenue|ave|road|rd|boulevard|blvd|lane|ln|drive|court|terrace|parkway|pkwy|highway|hwy)\b\.?""" +
            """(?:,?\s+(?:apt|unit|suite|ste|apartment|#)\.?\s*\w+)?)""",
        "[address]" to """\b[A-Z]{2}\s+\d{5}(?:-\d{4})?\b""",
        "[handle]" to """(?<![\w/.])@[A-Za-z0-9_][A-Za-z0-9_.-]{1,38}\b""",
        "[key]" to """\b(?=[A-Za-z_-]*\d)(?=[\d_-]*[A-Za-z])[A-Za-z0-9_-]{32,}\b""",
    ).map { (mark, pattern) -> mark to Regex(pattern) }

    /** The owner's own card (ContactCard's names), a whole name before its parts. */
    private val OWN = listOf("email" to "[email]", "phone" to "[phone]", "name" to "[name]", "street" to "[address]",
        "postal_code" to "[address]", "city" to "[address]", "given_name" to "[name]", "family_name" to "[name]")

    fun redact(text: String, own: Map<String, String> = emptyMap()): String {
        // the patterns first: a name taken out of the middle of an email address would leave the rest standing
        var out = RULES.fold(text) { t, (mark, rule) -> rule.replace(t) { mark } }
        for ((field, mark) in OWN) {
            val value = own[field]?.trim().orEmpty()
            if (value.length >= 3) out = Regex("(?<!\\w)" + Regex.escape(value) + "(?!\\w)", RegexOption.IGNORE_CASE).replace(out) { mark }
        }
        return out
    }
}
