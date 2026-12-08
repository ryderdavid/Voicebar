package com.ryderdavid.voicebar

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class HostOfTest {
    @Test fun readsTheHostFromWhatTheAddressBarShows() {
        assertEquals("theverge.com", GboardButtonService.hostOf("https://www.theverge.com/auth/login"))
        assertEquals("theverge.com", GboardButtonService.hostOf("theverge.com/auth?x=1"))
        assertEquals("a.example.org", GboardButtonService.hostOf("http://a.example.org:8080/"))
        assertNull(GboardButtonService.hostOf("search or type URL"))
        assertNull(GboardButtonService.hostOf(""))
        assertNull(GboardButtonService.hostOf(null))
    }
}
