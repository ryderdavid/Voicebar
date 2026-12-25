package com.ryderdavid.voicebar.voice

import android.text.InputType
import android.view.inputmethod.EditorInfo
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ChatAppsTest {
    private val text = InputType.TYPE_CLASS_TEXT
    private val multi = text or InputType.TYPE_TEXT_FLAG_MULTI_LINE

    @Test fun messagingAppsAreChats() {
        assertTrue(ChatApps.isChat("com.google.android.apps.messaging", multi, 0))
        assertTrue(ChatApps.isChat("com.Slack", multi, 0))
        assertTrue(ChatApps.isChat("org.thoughtcrime.securesms", multi, EditorInfo.IME_ACTION_NONE))
    }

    @Test fun messageBoxesAnywhereAreChats() {
        assertTrue(ChatApps.isChat("com.example.app", text or InputType.TYPE_TEXT_VARIATION_SHORT_MESSAGE, 0))
        assertTrue(ChatApps.isChat("com.example.app", multi, EditorInfo.IME_ACTION_SEND))
    }

    @Test fun aiAppsAreMessageBoxesButNotMessaging() {
        fun box(pkg: String) = EditorInfo().apply { packageName = pkg; inputType = multi; imeOptions = EditorInfo.IME_ACTION_SEND }
        for (pkg in listOf("com.anthropic.claude", "com.openai.chatgpt", "app.pi", "com.ryderdavid.hermes_you.compose.dev", "com.t3tools.t3code")) {
            assertFalse(ChatApps.isMessaging(box(pkg)), pkg)
            assertTrue(ChatApps.isChat(box(pkg)), "$pkg is still a chat to the auto-listen guard")
        }
        for (pkg in listOf("com.whatsapp", "com.example.app", "app.pizza")) assertTrue(ChatApps.isMessaging(box(pkg)), pkg)
        assertFalse(ChatApps.isMessaging(null))
    }

    @Test fun everythingElseIsNot() {
        assertFalse(ChatApps.isChat("com.google.android.gm", multi, 0)) // Gmail body
        assertFalse(ChatApps.isChat("com.google.android.gm", text or InputType.TYPE_TEXT_VARIATION_EMAIL_SUBJECT, 0))
        assertFalse(ChatApps.isChat("com.google.android.keep", multi, 0))
        assertFalse(ChatApps.isChat("com.example.app", multi, EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_ENTER_ACTION))
        assertFalse(ChatApps.isChat("com.example.app", text, EditorInfo.IME_ACTION_SEARCH))
        // a chat app's search box or link field
        assertFalse(ChatApps.isChat("com.whatsapp", text or InputType.TYPE_TEXT_VARIATION_URI, 0))
        assertFalse(ChatApps.isChat("com.whatsapp", InputType.TYPE_CLASS_PHONE, 0))
    }

    @Test fun searchBoxesAreTheOnesThatSearch() {
        assertTrue(ChatApps.isSearch(text, EditorInfo.IME_ACTION_SEARCH, null))
        assertTrue(ChatApps.isSearch(text or InputType.TYPE_TEXT_VARIATION_URI, EditorInfo.IME_ACTION_GO, null)) // an address bar
        assertTrue(ChatApps.isSearch(text or InputType.TYPE_TEXT_VARIATION_FILTER, 0, null))
        assertTrue(ChatApps.isSearch(text, 0, "Search messages"))
        assertFalse(ChatApps.isSearch(multi, EditorInfo.IME_ACTION_SEND, "Message"))
        assertFalse(ChatApps.isSearch(text or InputType.TYPE_TEXT_VARIATION_PASSWORD, EditorInfo.IME_ACTION_SEARCH, null))
        assertFalse(ChatApps.isSearch(InputType.TYPE_CLASS_NUMBER, EditorInfo.IME_ACTION_SEARCH, null))
    }
}
