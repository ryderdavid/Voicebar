package com.ryderdavid.voicebar.voice

import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test

/** voicebar-qojk: a cleanup that adds what nobody said is never typed. Synthetic text only. */
class CleanupAdditionsTest {
    private fun fine(reply: String, raw: String, cleaned: String = "", dictionary: String = "") =
        assertNull(CleanupAdditions.find(reply, cleaned, raw, dictionary), "$raw => $reply")
    private fun invented(reply: String, raw: String, cleaned: String = "") =
        assertNotNull(CleanupAdditions.find(reply, cleaned, raw), "$raw => $reply")

    @Test fun inventedDetailsAreFound() {
        invented("I'll call you back in about 20 minutes.", "I'll call you back soon")
        invented("I'll call you back in twenty minutes.", "I'll call you back soon")
        invented("I'll put lunch in the calendar for everyone.", "I'll put lunch in with them")
        invented("Bring the blue folder to the front desk.", "bring the blue folder")
        invented("The red one costs 40 dollars.", "the red one costs dollars")
        invented("Dinner is at 7.", "dinner is at home")
        invented("I did not sign the form.", "I did sign the form")
        invented("Meet on Wednesday. Bring your laptop.", "Bring your laptop.", "Meet on")
    }

    @Test fun ordinaryCleanupsAreFine() {
        fine("I think we should go.", "um I I think uh we should we should go")
        fine("Meet on Wednesday.", "no wait wednesday", "Meet on Tuesday.")
        fine("Why can't you open it?", "why can you not open it")
        fine("I already said it's fine.", "already said it's fine")
        fine("I'm going to push it.", "I'm gonna push it")
        fine("Check Fastmail and GitHub by 3:30.", "check fast snail and get hub by three thirty")
        fine("Send the email to Home Assistant.", "send the e mail to homeassistant")
        fine("Lunch at 12:00, then the 3:15 train.", "lunch at noon then the quarter past three train")
        fine("Meet at 3:00 on the 21st.", "meet at three o'clock on the twenty first")
        fine("Make it 8 dp and \$6 a day.", "make it eight DP and six dollars a day")
        fine("Call me at 555-1234, okay?", "call me at five five five one two three four comma okay question mark")
        fine("We studied the Victorian period.", "we studied the victorian <period> period")
        fine("/reload", "forward slash reload")
        fine("Ask Siobhan about the turbulence.", "ask she von about the turbineets")
    }

    @Test fun aDictionaryTermMayBeLongerThanWhatWasHeard() {
        val dictionary = "- \"the lab\" → \"Northern Valley Research Center\""
        fine("Drive to Northern Valley Research Center.", "drive to the lab", dictionary = dictionary)
        invented("Drive to Northern Valley Research Center.", "drive to the lab")
    }

    @Test fun withRewordingOnOnlyNumbersAreChecked() {
        assertNull(CleanupAdditions.find("I would really appreciate your help.", "", "please you help", rewording = true))
        assertNotNull(CleanupAdditions.find("Please help me at 9.", "", "please you help", rewording = true))
    }

    @Test fun theDictationIsTypedAsHeardAfterOneRequest() {
        val server = MockWebServer()
        repeat(2) {
            server.enqueue(MockResponse().setBody(JSONObject().put("stop_reason", "end_turn").put("content", JSONArray().put(
                JSONObject().put("type", "text").put("text", "<text>I'll call you back in about 20 minutes.</text>"))).toString()))
        }
        server.start()
        try {
            val cleaner = ClaudeCleaner("key", ClaudeCleanupRequest.DEFAULT_MODEL, OkHttpClient(), server.url("/").toString().trimEnd('/'))
            assertEquals("I'll call you back soon.", cleaner.clean("I'll call you back soon."))
            assertNull(cleaner.problem)
            assertEquals(1, server.requestCount)
        } finally { server.shutdown() }
    }
}
