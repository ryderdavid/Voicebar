package com.ryderdavid.voicebar.swipe

import org.json.JSONArray
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * voicebar-kbl: a loop drawn over a key (Swype's sign for a doubled letter) is found, and nothing
 * else is: not FUTO's real swipes, not thousands of words drawn through the key centers, not a squiggle.
 */
@RunWith(RobolectricTestRunner::class)
class SwipeLoopTest {
    private val qwerty = mapOf(
        'q' to (0.05f to 1 / 6f), 'w' to (0.15f to 1 / 6f), 'e' to (0.25f to 1 / 6f), 'r' to (0.35f to 1 / 6f), 't' to (0.45f to 1 / 6f),
        'y' to (0.55f to 1 / 6f), 'u' to (0.65f to 1 / 6f), 'i' to (0.75f to 1 / 6f), 'o' to (0.85f to 1 / 6f), 'p' to (0.95f to 1 / 6f),
        'a' to (0.10046729f to 0.5f), 's' to (0.20046729f to 0.5f), 'd' to (0.30046729f to 0.5f), 'f' to (0.40046729f to 0.5f), 'g' to (0.50046729f to 0.5f),
        'h' to (0.60046729f to 0.5f), 'j' to (0.70046729f to 0.5f), 'k' to (0.80046729f to 0.5f), 'l' to (0.90046729f to 0.5f),
        'z' to (0.20046729f to 5 / 6f), 'x' to (0.30046729f to 5 / 6f), 'c' to (0.40046729f to 5 / 6f), 'v' to (0.50046729f to 5 / 6f),
        'b' to (0.60046729f to 5 / 6f), 'n' to (0.70046729f to 5 / 6f), 'm' to (0.80046729f to 5 / 6f),
    )
    private val keys = FloatArray(52).also { k -> for ((c, xy) in qwerty) { k[2 * (c - 'a')] = xy.first; k[2 * (c - 'a') + 1] = xy.second } }
    /** A key's width across and a row's height down, in the [0, 1] frame. */
    private val kw = 0.1f
    private val kh = 1 / 3f

    private fun at(c: Char) = qwerty.getValue(c)

    /**
     * A swipe along [stops], a point every 8 ms at a steady speed, pausing a little at each stop, with
     * a finger's smooth wobble of up to [jitter] keys (slow waves, a different pace across and down).
     */
    private fun path(stops: List<Pair<Float, Float>>, jitter: Float = 0f, rnd: Random = Random(1)): List<SwipeDecoder.Point> {
        val out = ArrayList<SwipeDecoder.Point>()
        var t = 0L
        val px = 150 + rnd.nextDouble() * 250; val py = 150 + rnd.nextDouble() * 250
        val fx = rnd.nextDouble() * 2 * PI; val fy = rnd.nextDouble() * 2 * PI
        fun add(x: Float, y: Float) {
            out += SwipeDecoder.Point(x + jitter * kw * sin(2 * PI * t / px + fx).toFloat(), y + jitter * kh * sin(2 * PI * t / py + fy).toFloat(), t); t += 8
        }
        for (i in stops.indices) {
            val (x, y) = stops[i]
            repeat(3) { add(x, y) }
            if (i == stops.lastIndex) break
            val (nx, ny) = stops[i + 1]
            val steps = (Math.hypot((nx - x).toDouble(), (ny - y).toDouble()) / 0.02).toInt().coerceAtLeast(2)
            for (s in 1 until steps) add(x + (nx - x) * s / steps, y + (ny - y) * s / steps)
        }
        return out
    }

    /**
     * [word]'s letters drawn through their centers, with a loop at letter [at]: [r] keys across,
     * [squash] of that tall, turning [degrees] (360 a closed loop), drawn from the top of the key.
     */
    private fun looped(word: String, at: Int, r: Float = 0.35f, squash: Float = 1f, degrees: Double = 360.0, clockwise: Boolean = true): List<SwipeDecoder.Point> {
        val stops = word.map { at(it) }
        val pre = path(stops.subList(0, at + 1))
        var t = pre.last().t
        val (cx, cy) = stops[at]
        val n = (degrees / 15).toInt()
        val mid = (1..n).map { i ->
            val a = (if (clockwise) 1 else -1) * degrees * PI / 180 * i / n
            SwipeDecoder.Point(cx + r * kw * sin(a).toFloat(), cy - r * squash * kh * (1 - cos(a)).toFloat(), t + 8L * i)
        }
        t = mid.last().t
        val post = path(listOf(mid.last().x to mid.last().y) + stops.subList(at + 1, stops.size)).map { SwipeDecoder.Point(it.x, it.y, it.t + t + 8) }
        return pre + mid + post
    }

    @Test fun aLoopIsFoundOverItsKey() {
        for (r in listOf(0.2f, 0.3f, 0.4f, 0.5f)) for (cw in listOf(true, false)) {
            val loops = SwipeDecoder.loops(looped("god", 1, r, clockwise = cw), keys)
            assertEquals(1, loops.size, "r $r clockwise $cw: ${loops.map { it.letters }}")
            assertTrue('o' in loops[0].letters, "r $r: ${loops[0].letters}")
        }
        // squashed, stretched, not quite closed, at the very end, and mid-way through a longer word
        fun one(name: String, pts: List<SwipeDecoder.Point>, letter: Char) {
            val loops = SwipeDecoder.loops(pts, keys)
            assertTrue(loops.size == 1 && letter in loops[0].letters, "$name: ${loops.map { it.letters }}")
        }
        one("to, squashed", looped("to", 1, 0.4f, squash = 0.6f), 'o')
        one("of, stretched", looped("of", 1, 0.3f, squash = 1.6f), 'f')
        one("lok, 310 degrees", looped("lok", 1, 0.35f, degrees = 310.0), 'o')
        one("al, at the end", looped("al", 1), 'l')
        one("comite, on the m", looped("comite", 2), 'm')
    }

    @Test fun aSquiggleIsNotALoop() {
        val stops = "god".map { at(it) }
        val pre = path(stops.subList(0, 2))
        val (cx, cy) = stops[1]
        val mid = (1..16).map { i -> SwipeDecoder.Point(cx + 0.35f * kw * listOf(0f, 1f, 0f, -1f)[i % 4], cy + 0.03f * (i % 2), pre.last().t + 8L * i) }
        val post = path(stops.subList(1, 3)).map { SwipeDecoder.Point(it.x, it.y, it.t + mid.last().t + 8) }
        assertEquals(0, SwipeDecoder.loops(pre + mid + post, keys).size)
    }

    /**
     * Thousands of words drawn through their keys, plain and with a finger's wobble. Hardly any reads
     * as a loop (a few really do go round in a circle: "address" jittered, d-r-e-s), and none where it
     * would matter: a loop only helps a word that doubles the letter under it, so it could only swap
     * a word for its doubled twin ("god" for "good"), and no such twin is there to swap in.
     */
    @Test fun wordsDrawnThroughTheirKeysAreNotTakenForLoops() {
        val lines = File("src/main/assets/words_en.txt").readLines()
        val all = lines.map { it.substringBefore('\t').lowercase() }.filter { w -> w.all { it in 'a'..'z' } }
        val twins = all.groupBy { SwipeDecoder.single(it) }
        val words = all.filter { it.length > 1 }.distinct().take(5000)
        val rnd = Random(7)
        val loopy = ArrayList<String>(); val harmful = ArrayList<String>()
        for (w in words) for (wobble in listOf(0f, 0.08f)) {
            val loops = SwipeDecoder.loops(path(w.map { at(it) }, jitter = wobble, rnd = rnd), keys)
            if (loops.isEmpty()) continue
            loopy += "$w${if (wobble > 0) " (wobbly)" else ""} ${loops.map { it.letters }}"
            val mine = SwipeDecoder.doubledLetters(w)
            val swap = twins[SwipeDecoder.single(w)].orEmpty().filter { t -> t != w && loops.any { l -> l.letters.any { it in SwipeDecoder.doubledLetters(t) && it !in mine } } }
            if (swap.isNotEmpty()) harmful += "$w -> $swap"
        }
        println("loop-shaped words: ${loopy.size} of ${2 * words.size}: $loopy")
        assertTrue(harmful.isEmpty(), "a loop read in these would swap the word for a doubled twin: $harmful")
        assertTrue(loopy.size <= words.size / 500, "too many words read as loops: $loopy")
    }

    @Test fun noLoopInFutosRealSwipes() {
        val fixtures = javaClass.classLoader!!.getResourceAsStream("swipe/fixtures.json")!!.bufferedReader().readText().let { JSONArray(it) }
        val found = ArrayList<String>()
        for (i in 0 until fixtures.length()) {
            val f = fixtures.getJSONObject(i)
            val xs = f.getJSONArray("x"); val ys = f.getJSONArray("y"); val ts = f.getJSONArray("t")
            val pts = List(xs.length()) { SwipeDecoder.Point(xs.getDouble(it).toFloat(), ys.getDouble(it).toFloat(), ts.getLong(it)) }
            val loops = SwipeDecoder.loops(pts, keys)
            if (loops.isNotEmpty()) found += "${f.getString("word")} ${loops.map { it.letters }}"
        }
        assertTrue(found.isEmpty(), "loops in real swipes: $found")
    }

    @Test fun aLoopFavorsTheWordDoublingItsLetter() {
        assertEquals(setOf('o'), SwipeDecoder.doubledLetters("good"))
        assertEquals(setOf('m', 't', 'e'), SwipeDecoder.doubledLetters("committee"))
        assertEquals(emptySet(), SwipeDecoder.doubledLetters("god"))
        val found = listOf(SwipeDecoder.Candidate("to", 4.0), SwipeDecoder.Candidate("too", -4.0), SwipeDecoder.Candidate("top", 1.0))
        assertEquals("too", SwipeDecoder.withLoops(found, listOf(SwipeDecoder.Loop(setOf('o')))).first().word)
        // a loop elsewhere changes nothing
        assertEquals("to", SwipeDecoder.withLoops(found, listOf(SwipeDecoder.Loop(setOf('k')))).first().word)
        assertEquals("to", SwipeDecoder.withLoops(found, emptyList()).first().word)
    }
}
