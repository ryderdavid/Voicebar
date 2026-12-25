package com.ryderdavid.voicebar

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ryderdavid.voicebar.voice.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * voicebar-495c.15: Gemini Transcribe Live on a real phone, with no one talking. A spoken clip (assets/gemini/clip.wav,
 * 16 kHz 16-bit mono, made with the Mac's `say`) goes through the app's own Gemini code in 100 ms chunks at real time
 * (faster loses words), the way a dictation sends it. Every step is logged under the tag VoicebarApp ("speech: ...").
 *
 * Uses the Gemini key already saved in the app (its API keys page), or with -e relay ws://127.0.0.1:8799 goes through
 * tools/gemini_relay.py on the Mac (adb reverse tcp:8799 tcp:8799), which adds the key there, so the key never
 * reaches the phone. Skipped with neither. Never stages or prints a key.
 * Run: adb shell am instrument -w -e class com.ryderdavid.voicebar.GeminiLiveOnDeviceTest \
 *   com.ryderdavid.voicebar.test/androidx.test.runner.AndroidJUnitRunner
 * Options: -e stream true (through CloudStream with the speech test, as the app does), -e verbatim false (SMART mode).
 */
@RunWith(AndroidJUnit4::class)
class GeminiLiveOnDeviceTest {
    @Test fun clipComesBackAsWords() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val args = InstrumentationRegistry.getArguments()
        val relay = args.getString("relay")
        val key = if (relay != null) "relay" else Secrets.get(context, Secrets.GEMINI)
        assumeTrue("No Gemini key saved in the app and no relay: enter it on its API keys page", !key.isNullOrBlank())

        val log = ArrayList<String>()
        fun note(s: String) { synchronized(log) { log += s }; AppLog.log("speech", "[on-device test] $s") }
        val t0 = System.nanoTime()
        fun ms() = (System.nanoTime() - t0) / 1_000_000

        val wav = instrumentation.context.assets.open("gemini/clip.wav").use { it.readBytes() }
        val pcm = wav.copyOfRange(44, wav.size) // a plain 44-byte RIFF header from `say`
        val http = okhttp3.OkHttpClient.Builder().build()
        val terms = runCatching { Dictionary.of(context).keyterms() }.getOrDefault(emptyList())
        val mode = if (args.getString("verbatim") == "false") GeminiLiveProtocol.Mode.SMART else GeminiLiveProtocol.Mode.VERBATIM
        val gemini = { GeminiLiveTranscriber(key!!, http, vocabulary = terms, mode = mode,
            baseUrl = relay ?: "wss://generativelanguage.googleapis.com", log = { note(it) }) }
        val t: Transcriber = if (args.getString("stream") == "true")
            CloudStream(open = gemini, speech = { SileroSpeechTest(context) }, sessionLimitMs = GeminiLiveTranscriber.SESSION_LIMIT_MS, log = { note(it) })
        else gemini()

        val committed = ArrayList<String>()
        var partial = ""
        val errors = ArrayList<String>()
        val ready = CountDownLatch(1)
        t.start(object : Transcriber.Listener {
            override fun onPartial(text: String) { partial = text }
            override fun onCommitted(text: String) { synchronized(committed) { committed += text }; note("committed at ${ms()} ms: $text") }
            override fun onError(message: String) { synchronized(errors) { errors += message }; note("error at ${ms()} ms: $message") }
            override fun onReady() { note("ready at ${ms()} ms"); ready.countDown() }
        })

        val chunk = 3200 // 100 ms
        var at = 0
        while (at < pcm.size) {
            val end = minOf(pcm.size, at + chunk)
            t.send(pcm.copyOfRange(at, end))
            at = end
            Thread.sleep(100)
        }
        repeat(10) { t.send(ByteArray(chunk)); Thread.sleep(100) } // a second of quiet after the words
        note("audio sent at ${ms()} ms; ready=${ready.count == 0L}")
        val done = CountDownLatch(1)
        t.finish { done.countDown() }
        assertTrue("finish never completed", done.await(15, TimeUnit.SECONDS))

        val text = synchronized(committed) { committed.joinToString(" ") }.ifBlank { partial }
        note("result at ${ms()} ms: \"$text\" (errors: ${errors.joinToString("; ").ifEmpty { "none" }})")
        val report = synchronized(log) { log.joinToString("\n") }
        assertTrue("Gemini never got ready.\n$report", ready.count == 0L)
        assertTrue("No words back.\n$report", text.isNotBlank())
        val lower = text.lowercase()
        assertTrue("Words missing: \"$text\"\n$report", "report" in lower && "friday" in lower && "table" in lower)
    }

    /**
     * The phone's own path to Google (TLS, the WebSocket, any VPN), which the relay skips: a made-up key must be
     * refused at once (1007 from the Mac in about 0.3 s). Silence until the timeout means the path itself stalls.
     */
    @Test fun directPathIsRefusedQuicklyWithAWrongKey() {
        val log = ArrayList<String>()
        fun note(s: String) { synchronized(log) { log += s }; AppLog.log("speech", "[on-device test, wrong key] $s") }
        val t0 = System.nanoTime()
        fun ms() = (System.nanoTime() - t0) / 1_000_000
        val http = okhttp3.OkHttpClient.Builder().build()
        val t = GeminiLiveTranscriber("not-a-real-key", http, log = { note(it) })
        val answered = CountDownLatch(1)
        var how = ""
        t.start(object : Transcriber.Listener {
            override fun onPartial(text: String) {}
            override fun onCommitted(text: String) {}
            override fun onError(message: String) { how = "error at ${ms()} ms: $message"; note(how); answered.countDown() }
            override fun onReady() { how = "ready?! at ${ms()} ms"; note(how); answered.countDown() }
        })
        repeat(10) { t.send(ByteArray(3200)); Thread.sleep(100) }
        val got = answered.await(10, TimeUnit.SECONDS)
        t.cancel()
        val report = synchronized(log) { log.joinToString("\n") }
        assertTrue("No answer from Google in 10 s over the phone's own path.\n$report", got)
        assertFalse("A made-up key was accepted?\n$report", how.startsWith("ready"))
    }
}
