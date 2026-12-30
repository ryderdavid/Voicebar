package com.ryderdavid.voicebar.report

import org.json.JSONObject
import org.junit.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The same cases as the Mac's rules (tools/autofix/tests/test_redact.py). */
class RedactorTest {
    private val data = JSONObject(File("../tools/autofix/tests/redaction_cases.json").readText())
    private val own = data.getJSONObject("own").let { o -> o.keys().asSequence().associateWith { o.getString(it) } }

    @Test fun theSharedCases() {
        val cases = data.getJSONArray("cases")
        assertTrue(cases.length() > 10)
        for (i in 0 until cases.length()) cases.getJSONObject(i).let {
            assertEquals(it.getString("out"), Redactor.redact(it.getString("in"), own))
            assertEquals(it.getString("out"), Redactor.redact(it.getString("out"), own), "a second time changes nothing")
        }
    }

    @Test fun withoutAContactCardThePatternsStillWork() = assertEquals("Mail [email]", Redactor.redact("Mail a.b@example.com"))
}
