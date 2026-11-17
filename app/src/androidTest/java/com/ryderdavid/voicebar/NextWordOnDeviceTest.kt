package com.ryderdavid.voicebar

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ryderdavid.voicebar.voice.FutoContextLm
import com.ryderdavid.voicebar.voice.NextWordCheck
import com.ryderdavid.voicebar.voice.SmolLm
import org.junit.Assume.assumeTrue
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Opt-in, no network, microphone, preferences, IME switching, or message sending. */
@RunWith(AndroidJUnit4::class)
class NextWordOnDeviceTest {
    @Test fun initialContractionsWithRealModels() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("semanticProbe") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        check(context.packageName.endsWith(".semanticprobe")) { "Use -PsemanticProbe to protect the running keyboard" }
        check(SmolLm.ready(context)) { "Copy the verified model pack into the isolated probe first" }
        val smol = SmolLm.load(context)
        try {
            val cases = listOf(
                Triple("Were", "on", "We're"), Triple("Were", "going", "We're"),
                Triple("Its", "a", "It's"), Triple("Your", "welcome", "You're"),
                Triple("Their", "coming", "They're"), Triple("There", "coming", "They're"),
                Triple("Were", "you", "Were"), Triple("Were", "they", "Were"),
                Triple("Were", "there", "Were"), Triple("Were", "all", "Were"),
                Triple("Were", "the", "Were"), Triple("Were", "most", "Were"),
                Triple("Were", "more", "Were"), Triple("Were", "children", "Were"),
                Triple("Were", "problems", "Were"), Triple("We're", "the", "We're"),
                Triple("Its", "own", "Its"), Triple("Its", "color", "Its"),
                Triple("Your", "phone", "Your"), Triple("Your", "turn", "Your"),
                Triple("Their", "house", "Their"), Triple("There", "are", "There"),
            )
            for ((word, next, want) in cases) {
                val p = NextWordCheck.Pending(word, "")
                var guard: FutoContextLm? = null
                val began = android.os.SystemClock.uptimeMillis()
                val got = try {
                    NextWordCheck.choose(p, next, smol::score, { before, candidates ->
                        val g = guard ?: FutoContextLm.load(context).also { guard = it }
                        g.score(before, candidates)
                    }) ?: word
                } finally { guard?.close() }
                android.util.Log.i("NextWordProbe", "$word $next -> $got (${android.os.SystemClock.uptimeMillis() - began} ms)")
                assertEquals("$word $next", want, got)
            }
        } finally { smol.close() }
    }
}
