package com.ryderdavid.voicebar.extensions

/**
 * voicebar-f11u: the one-time code in a notification's text, if it has one. A number counts only
 * with a word like "code" or "verification" near it, and not when it's a price, a date, a phone
 * number or another kind of code (promo, zip, order).
 */
object PasscodeFinder {
    /** How far, in characters, a code can be from the word that says what it is. */
    private const val NEAR = 80

    private val WORDS = Regex(
        """pass-?code|\bcodes?\b|\botp\b|one[- ]time|verif\w*|authenticat\w*|2fa|two[- ]factor|\bpin\b|c[oó]digo|codice|\bkode?\b|best[aä]tigung\w*|验证码|驗證碼|認証|인증""",
        RegexOption.IGNORE_CASE)
    /** Other kinds of code: the word "code" in these doesn't count. */
    private val OTHER_CODES = Regex(
        """(promo\w*|discount|coupon|voucher|referral|gift|zip|postal|post|area|country|error|tracking|booking|reservation|order|product|source|qr|bar|dress|sort|swift|invite)[ -]?codes?\b""",
        RegexOption.IGNORE_CASE)
    private val LINK = Regex("""\bhttps?://\S+|\bwww\.\S+""", RegexOption.IGNORE_CASE)
    private val PHONE = Regex("""(\+\d{1,3}[ .-]?)?\(?\b\d{3}\)?[ .-]\d{3}[ .-]\d{4}\b|\+\d{7,15}\b""")
    private val WEB_OTP = Regex("""(?m)^@[\w.-]+\.\w+ #([A-Za-z0-9]{4,10})\b""")
    private val CANDIDATE = Regex("""(?<![\w])(?:G-)?(\d{3}[- ]\d{3}|\d{4}[- ]\d{4}|\d{4,8}|(?=[A-Z0-9]*\d)(?=[A-Z0-9]*[A-Z])[A-Z0-9]{5,8})(?!\w)""")
    /** What just before a number makes it something else: money, a card or account's last digits, an order, part of a longer number. */
    private val NOT_AFTER = Regex("""([$€£¥₹#]\s?|\d[.,:/-]|\b(usd|eur|gbp|cad|aud|ending( in| with)?|ends in|order|invoice|account|acct|case|ticket|ref|card|call|text|dial|suite|apt|ext)\W{0,3}(no\.?|number|is)?\W{0,3})$""", RegexOption.IGNORE_CASE)
    private val NOT_BEFORE = Regex("""^([.,:/]\d|-\d|\s?(%|usd|eur|gbp|dollars|euros|points|miles|minutes|people)\b|%)""", RegexOption.IGNORE_CASE)
    private val YEAR = Regex("(19|20)\\d\\d")
    private val SAYS_IT = Regex("""(\bis|:|：|=|\buse|\benter)\s*$""", RegexOption.IGNORE_CASE)

    /** Whether a box's hint or name ([words]) says it's for a code. */
    fun asksFor(words: String) = WORDS.containsMatchIn(words.replace('_', ' ')) && !OTHER_CODES.containsMatchIn(words.replace('_', ' '))

    fun find(text: String): String? {
        WEB_OTP.find(text)?.let { return it.groupValues[1] }
        // blanked out rather than cut, so distances stay true
        fun String.blank(r: Regex) = r.replace(this) { " ".repeat(it.value.length) }
        val t = text.blank(LINK).blank(PHONE)
        val words = WORDS.findAll(t.blank(OTHER_CODES)).map { it.range }.toList()
        if (words.isEmpty()) return null
        return CANDIDATE.findAll(t).mapNotNull { m ->
            val before = t.substring(maxOf(0, m.range.first - 24), m.range.first)
            val after = t.substring(m.range.last + 1).take(12)
            if (NOT_AFTER.containsMatchIn(before) || NOT_BEFORE.containsMatchIn(after)) return@mapNotNull null
            val gap = words.minOf { w -> if (w.first > m.range.last) w.first - m.range.last else maxOf(0, m.range.first - w.last) }
            if (gap > NEAR) return@mapNotNull null
            val says = SAYS_IT.containsMatchIn(before) || after.trimStart().startsWith("is ", ignoreCase = true)
            val code = m.groupValues[1].filter { it.isLetterOrDigit() }
            if (YEAR.matches(code) && !says) return@mapNotNull null
            code to gap - (if (says) NEAR else 0) - (if (code.length == 6) 10 else 0)
        }.minByOrNull { it.second }?.first
    }
}
