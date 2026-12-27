package com.ryderdavid.voicebar.extensions

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** voicebar-f11u: made-up notifications, with a one-time code or without. */
class PasscodeFinderTest {
    private fun code(expected: String, text: String) = assertEquals(expected, PasscodeFinder.find(text), text)
    private fun none(text: String) = assertNull(PasscodeFinder.find(text), text)

    @Test fun findsCodes() {
        code("482913", "Your Example verification code is 482913. Don't share it.")
        code("482913", "482913 is your Example code")
        code("482913", "G-482913 is your Google verification code.")
        code("482913", "Your code: 482-913")
        code("482913", "Use 482 913 to sign in. This one-time passcode expires in 10 minutes.")
        code("4821", "Your PIN is 4821")
        code("48291376", "OTP: 48291376")
        code("7F3K9Q", "Enter 7F3K9Q to verify your email")
        code("2026", "Your code is 2026")
        code("482913", "Example Bank: code 482913 for a $1500 payment to card ending in 9921. Call 555-201-4821 if this wasn't you.")
        code("482913", "Sign in to Example\nYour security code\n482913\nIt expires at 10:45")
        code("482913", "Example code 111 222\n\n@example.com #482913")
        code("482913", "Tu código de verificación es 482913")
        code("482913", "验证码：482913")
    }

    @Test fun leavesOtherNumbersAlone() {
        none("Dinner at 1830 tomorrow?")
        none("Your order 482913 has shipped")
        none("Use promo code SAVE20 for 20% off")
        none("Your discount code 482913 ends soon")
        none("My zip code is 94110")
        none("Verify your payment of $4821")
        none("Verification call from 555-201-4821")
        none("Verified: your card ending in 4821 was charged")
        none("New code of conduct for 2026")
        none("Verify at https://example.com/482913")
        none("")
    }
}
