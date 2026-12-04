package com.ryderdavid.voicebar.swipe

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ryderdavid.voicebar.voice.FutoContextLm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * voicebar-ehp.9: swipes drawn through the key centers for "god" (and slipped toward f), decoded
 * with and without FUTO's context model after "Greek", every score logged. A swipe can't show a
 * doubled letter, so "good" mustn't win on a length bonus for an o never drawn: after "Greek" it's
 * "god"; with nothing before it, the commoner "good".
 */
@RunWith(AndroidJUnit4::class)
class SwipeContextOnDeviceTest {
    private val qwerty = mapOf(
        'q' to (0.05f to 1 / 6f), 'w' to (0.15f to 1 / 6f), 'e' to (0.25f to 1 / 6f), 'r' to (0.35f to 1 / 6f), 't' to (0.45f to 1 / 6f),
        'y' to (0.55f to 1 / 6f), 'u' to (0.65f to 1 / 6f), 'i' to (0.75f to 1 / 6f), 'o' to (0.85f to 1 / 6f), 'p' to (0.95f to 1 / 6f),
        'a' to (0.10046729f to 0.5f), 's' to (0.20046729f to 0.5f), 'd' to (0.30046729f to 0.5f), 'f' to (0.40046729f to 0.5f), 'g' to (0.50046729f to 0.5f),
        'h' to (0.60046729f to 0.5f), 'j' to (0.70046729f to 0.5f), 'k' to (0.80046729f to 0.5f), 'l' to (0.90046729f to 0.5f),
        'z' to (0.20046729f to 5 / 6f), 'x' to (0.30046729f to 5 / 6f), 'c' to (0.40046729f to 5 / 6f), 'v' to (0.50046729f to 5 / 6f),
        'b' to (0.60046729f to 5 / 6f), 'n' to (0.70046729f to 5 / 6f), 'm' to (0.80046729f to 5 / 6f),
    )

    /** A swipe along [stops] (x, y), a point every 8 ms at a steady finger speed, pausing a little at each stop. */
    private fun path(stops: List<Pair<Float, Float>>): List<SwipeDecoder.Point> {
        val out = ArrayList<SwipeDecoder.Point>()
        var t = 0L
        for (i in stops.indices) {
            val (x, y) = stops[i]
            repeat(3) { out += SwipeDecoder.Point(x, y, t); t += 8 }
            if (i == stops.lastIndex) break
            val (nx, ny) = stops[i + 1]
            val steps = (Math.hypot((nx - x).toDouble(), (ny - y).toDouble()) / 0.02).toInt().coerceAtLeast(2)
            for (s in 1 until steps) { out += SwipeDecoder.Point(x + (nx - x) * s / steps, y + (ny - y) * s / steps, t); t += 8 }
        }
        return out
    }

    private fun at(c: Char) = qwerty.getValue(c)
    private fun between(a: Char, b: Char, f: Float) = at(a).let { p -> at(b).let { q -> (p.first + (q.first - p.first) * f) to (p.second + (q.second - p.second) * f) } }

    @Test fun greekGod() {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val models = SwipeModels.load(target)
        val lexicon = SwipeDecoder.Lexicon.parse(target.assets.open("words_en.txt").bufferedReader().lineSequence())
        val keys = FloatArray(52).also { k -> for ((c, xy) in qwerty) { k[2 * (c - 'a')] = xy.first; k[2 * (c - 'a') + 1] = xy.second } }
        val lm = FutoContextLm.load(target)
        val swipes = listOf(
            "god, on center" to path(listOf(at('g'), at('o'), at('d'))),
            "god, started 30% toward f" to path(listOf(between('g', 'f', .3f), at('o'), at('d'))),
            "god, started halfway to f" to path(listOf(between('g', 'f', .5f), at('o'), at('d'))),
        )
        val log = StringBuilder("\n")
        for (before in listOf("Greek ", "I love Greek ", "the ancient Greek ")) {
            val s = lm.score(before, listOf("god", "good", "food", "gods", "goes"))!!
            log.append("context \"$before\": god ${"%.2f".format(s[0])} good ${"%.2f".format(s[1])} food ${"%.2f".format(s[2])} gods ${"%.2f".format(s[3])} goes ${"%.2f".format(s[4])}\n")
        }
        for ((name, pts) in swipes) {
            val plain = models.decode(pts, keys, lexicon, 6)
            if (name == "god, on center") assertEquals("nothing before: the commoner word", "good", plain.first().word)
            log.append("$name, no context: ${plain.joinToString { "${it.word} ${"%.2f".format(it.score)}" }}\n")
            for (before in listOf("Greek ", "the ancient Greek ")) {
                var asked: List<String> = emptyList(); var said: FloatArray? = null
                val ranked = models.decode(pts, keys, lexicon, 6, { c -> asked = c; lm.score(before, c).also { said = it } })
                log.append("$name, after \"$before\": ${ranked.joinToString { "${it.word} ${"%.2f".format(it.score)}" }}\n")
                // halfway between f and g, "Greek food" (a common phrase) is as fair a reading
                if (name.contains("halfway")) assertTrue("$name, after \"$before\": ${ranked.first().word}", ranked.first().word in setOf("god", "food"))
                else assertEquals("$name, after \"$before\"", "god", ranked.first().word)
                log.append("    context odds: ${asked.indices.joinToString { "${asked[it]} ${"%.1f".format(said!![it])}" }}\n")
            }
        }
        android.util.Log.i("SwipeContextOnDeviceTest", log.toString())
    }

    @Test fun wordsWithADoubledLetterStillComeOutInContext() {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val models = SwipeModels.load(target)
        val lexicon = SwipeDecoder.Lexicon.parse(target.assets.open("words_en.txt").bufferedReader().lineSequence())
        val keys = FloatArray(52).also { k -> for ((c, xy) in qwerty) { k[2 * (c - 'a')] = xy.first; k[2 * (c - 'a') + 1] = xy.second } }
        val lm = FutoContextLm.load(target)
        // the letters as drawn (a doubled letter drawn once), what comes before, the word meant
        // ("Me too" isn't here: FUTO's context model itself prefers "Me to", with or without this fix)
        val cases = listOf(
            Triple("god", "It was a really ", "good"), Triple("of", "Please turn it ", "off"), Triple("al", "I ate it ", "all"),
            Triple("wil", "I ", "will"), Triple("lok", "Take a ", "look"), Triple("se", "Nice to ", "see"),
            Triple("ned", "I ", "need"), Triple("fod", "I love Greek ", "food"),
            Triple("of", "One ", "of"), Triple("to", "I want ", "to"), Triple("hapy", "I'm so ", "happy"),
        )
        val log = StringBuilder("\n")
        var wrong = 0
        for ((drawn, before, meant) in cases) {
            val got = models.decode(path(drawn.map { at(it) }), keys, lexicon, 4, { c -> lm.score(before, c) })
            if (got.first().word != meant) wrong++
            val pair = listOf(meant, got.first().word, got[1].word).distinct()
            log.append("   context: " + pair.zip(lm.score(before, pair)!!.toList()).joinToString { "${it.first} ${"%.2f".format(it.second)}" } + "\n")
            log.append("${if (got.first().word == meant) "ok " else "NO "} \"$before\" + $drawn -> ${got.joinToString { "${it.word} ${"%.2f".format(it.score)}" }} (meant $meant)\n")
        }
        android.util.Log.i("SwipeContextOnDeviceTest", log.toString())
        assertEquals(log.toString(), 0, wrong)
    }

    /** [stops] with a loop drawn at stop [at], [r] keys across, from the key's middle round above it. */
    private fun looped(stops: List<Pair<Float, Float>>, at: Int, r: Float): List<SwipeDecoder.Point> {
        val pre = path(stops.subList(0, at + 1)); val t = pre.last().t
        val (cx, cy) = stops[at]
        val mid = (1..24).map { i -> val a = 2 * Math.PI * i / 24
            SwipeDecoder.Point(cx + r * 0.1f * Math.sin(a).toFloat(), cy - r / 3f * (1 - Math.cos(a)).toFloat(), t + 8L * i) }
        val post = path(stops.subList(at, stops.size)).map { SwipeDecoder.Point(it.x, it.y, it.t + mid.last().t + 8) }
        return pre + mid + post
    }

    /** voicebar-kbl: a loop over a letter (Swype's sign) doubles it, even where context prefers the single one. */
    @Test fun aLoopDoublesTheLetterEvenAgainstContext() {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val models = SwipeModels.load(target)
        val lexicon = SwipeDecoder.Lexicon.parse(target.assets.open("words_en.txt").bufferedReader().lineSequence())
        val keys = FloatArray(52).also { k -> for ((c, xy) in qwerty) { k[2 * (c - 'a')] = xy.first; k[2 * (c - 'a') + 1] = xy.second } }
        val lm = FutoContextLm.load(target)
        // letters drawn, the one looped, what comes before, the word meant
        val cases = listOf(
            listOf("to", "1", "I want ", "too"), listOf("to", "1", "Me ", "too"), listOf("of", "1", "One ", "off"),
            listOf("of", "1", "Please turn it ", "off"), listOf("god", "1", "Greek ", "good"), listOf("god", "1", "It was a really ", "good"),
            listOf("lok", "1", "Take a ", "look"), listOf("al", "1", "I ate it ", "all"), listOf("hapy", "2", "I'm so ", "happy"),
            listOf("se", "1", "Nice to ", "see"),
        )
        val log = StringBuilder("\n")
        var wrong = 0
        for ((drawn, i, before, meant) in cases) for (r in listOf(0.3f, 0.45f)) {
            val pts = looped(drawn.map { at(it) }, i.toInt(), r)
            val got = models.decode(pts, keys, lexicon, 4, { c -> lm.score(before, c) })
            if (got.first().word != meant) wrong++
            log.append("${if (got.first().word == meant) "ok " else "NO "} \"$before\" + $drawn, loop r $r -> ${got.joinToString { "${it.word} ${"%.2f".format(it.score)}" }} (meant $meant)\n")
        }
        android.util.Log.i("SwipeContextOnDeviceTest", log.toString())
        assertEquals(log.toString(), 0, wrong)
    }
}
