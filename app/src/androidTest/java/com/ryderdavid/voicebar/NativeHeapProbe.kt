package com.ryderdavid.voicebar

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ryderdavid.voicebar.voice.FutoContextLm
import com.ryderdavid.voicebar.voice.LocalLm
import com.ryderdavid.voicebar.voice.Parakeet
import com.ryderdavid.voicebar.voice.SileroGate
import com.ryderdavid.voicebar.voice.SileroSpeechTest
import com.ryderdavid.voicebar.voice.SmolLm
import com.ryderdavid.voicebar.voice.Voiceprint
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Explicitly requested measurements, not a regression gate or proof that a leak is fixed.
 * No microphone, network requests, setting changes or model downloads. Each run isolates one
 * native path in the app's process while tools/native_heap.py collects counters and stacks.
 *
 * Build with -PprofileNative assembleReleaseAndroidTest. Run this class alone with
 * am instrument -w -e class com.ryderdavid.voicebar.NativeHeapProbe
 *   -e nativeHeapScenario vad -e nativeHeapIterations 10
 *   com.ryderdavid.voicebar.test/androidx.test.runner.AndroidJUnitRunner
 */
@RunWith(AndroidJUnit4::class)
class NativeHeapProbe {
    @Test fun measureOneNativePath() {
        val args = InstrumentationRegistry.getArguments()
        val scenario = args.getString("nativeHeapScenario")
        assumeTrue("Native memory probes are opt-in", scenario != null)
        val iterations = args.getString("nativeHeapIterations", "10").toInt()
        require(iterations in 1..30)
        val audioSeconds = args.getString("nativeHeapAudioSeconds", "1").toInt()
        require(audioSeconds in 1..20)
        val waitMs = args.getString("nativeHeapWaitMs", "0").toLong()
        require(waitMs in 0..10000)
        val holdMs = args.getString("nativeHeapHoldMs", "0").toLong()
        require(holdMs in 0..180000)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val silence = FloatArray(16000 * audioSeconds)
        NativeHeapLog.start()
        NativeHeapLog.event("probe.$scenario.begin")
        Thread.sleep(waitMs) // attach an external profiler before the model loads
        when (scenario) {
            "idle" -> repeat(iterations) { Thread.sleep(1000) }
            "vad" -> repeat(iterations) { i ->
                NativeHeapLog.event("probe.vad.$i.begin")
                val gate = SileroGate(context)
                try {
                    repeat(625) { gate.accept(FloatArray(512)) }
                    gate.flush()
                    while (gate.poll() != null) { /* drain finished speech */ }
                } finally { gate.release() }
                SileroSpeechTest(context).use { test -> repeat(625) { test.isSpeech(FloatArray(512)) } }
                NativeHeapLog.event("probe.vad.$i.end")
            }
            "voiceprint" -> {
                assumeTrue("Speaker model must already be downloaded", Voiceprint.pack.ready(context))
                try {
                    repeat(iterations) { i ->
                        repeat(20) { Voiceprint.Engine.embed(context, silence) }
                        NativeHeapLog.event("probe.voiceprint.$i.end")
                    }
                } finally { Voiceprint.Engine.release() }
            }
            "parakeet", "parakeet_idle" -> {
                assumeTrue("Parakeet must already be downloaded", Parakeet.ready(context))
                try {
                    val recognizer = Parakeet.Engine.get(context)
                    repeat(iterations) { i ->
                        val stream = recognizer.createStream()
                        try {
                            stream.acceptWaveform(silence, 16000)
                            recognizer.decode(stream)
                            recognizer.getResult(stream)
                        } finally { stream.release() }
                        NativeHeapLog.event("probe.parakeet.$i.end")
                    }
                    if (scenario == "parakeet_idle") {
                        Parakeet.Engine.done()
                        NativeHeapLog.event("probe.parakeet.idle.begin")
                        Thread.sleep(185000)
                        NativeHeapLog.event("probe.parakeet.idle.end")
                    }
                } finally { Parakeet.Engine.release() }
            }
            "gemma" -> {
                assumeTrue("Gemma must already be downloaded", LocalLm.ready(context))
                try {
                    repeat(iterations) { i ->
                        val reply = LocalLm.generate(context, "Reply with only the corrected sentence.",
                            "hello there.", 16, 30000)
                        NativeHeapLog.event("probe.gemma.$i.end")
                        check(reply.text != null) { reply.problem ?: "No model reply" }
                    }
                } finally { LocalLm.release() }
            }
            "futo", "smol", "smol_varied" -> {
                val smol = scenario.startsWith("smol")
                if (smol) assumeTrue("SmolLM2 must already be downloaded", SmolLm.ready(context))
                val model = if (smol) SmolLm.load(context) else FutoContextLm.load(context)
                try {
                    repeat(iterations) { i ->
                        repeat(20) { n ->
                            val before = if (scenario == "smol_varied")
                                List((i * 20 + n) % 96 + 1) { "a" }.joinToString(" ")
                            else "Hello there this is test $n"
                            model.score(before, listOf("one", "two", "three"))
                            model.predict("$before ", 3)
                        }
                        NativeHeapLog.event("probe.$scenario.$i.end")
                    }
                    if (holdMs > 0) {
                        NativeHeapLog.event("probe.$scenario.idle.begin")
                        Thread.sleep(holdMs)
                        NativeHeapLog.event("probe.$scenario.idle.end")
                    }
                } finally { model.close() }
            }
            else -> error("Unknown nativeHeapScenario: $scenario")
        }
        // Let asynchronous releases and deferred allocator cleanup settle; don't force GC/malloc trim.
        Thread.sleep(3000)
        NativeHeapLog.event("probe.$scenario.end")
    }
}
