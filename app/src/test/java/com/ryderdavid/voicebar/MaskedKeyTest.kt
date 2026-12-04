package com.ryderdavid.voicebar

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** voicebar-aat: the keys page shows only a key's last six characters. */
class MaskedKeyTest {
    @Test fun onlyTheLastSixShow() {
        assertEquals("••••••Xy12Ab", maskedKey("sk-proj-0123456789abcdefXy12Ab"))
        assertEquals("••••••Xy12Ab", maskedKey("  sk-ant-api03-zzzzXy12Ab \n"), "spaces around it don't count")
    }

    @Test fun aShortKeyNeverShowsMostOfItself() {
        assertEquals("••••••d", maskedKey("abcd"))
        assertEquals("••••••456", maskedKey("abc123456"))
        assertFalse("abc" in maskedKey("abcdefghij"))
    }
}
