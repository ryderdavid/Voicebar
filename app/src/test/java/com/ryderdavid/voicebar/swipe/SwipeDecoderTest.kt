package com.ryderdavid.voicebar.swipe

import org.json.JSONArray
import org.json.JSONObject
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Checked against real swipes from FUTO's swipe.futo.org test split (MIT): the resampling matches
 * the reference to float precision, and the search over the models' real output (run in ExecuTorch
 * on a Mac) gives the reference implementation's ranking, which is right for 29 of the 31.
 */
@RunWith(RobolectricTestRunner::class)
class SwipeDecoderTest {
    private val fixtures: List<JSONObject> = javaClass.classLoader!!.getResourceAsStream("swipe/fixtures.json")!!
        .bufferedReader().readText().let { JSONArray(it) }.let { a -> List(a.length()) { a.getJSONObject(it) } }

    private val lexicon by lazy { SwipeDecoder.Lexicon.parse(File("src/main/assets/words_en.txt").readLines().asSequence()) }

    private val params by lazy {
        val o = JSONObject(File("src/main/assets/swipe/scoring.json").readText()).getJSONObject(SwipeModels.SCORING_KEY)
        SwipeDecoder.Params(o.getDouble("gamma"), o.getDouble("lambda"), o.getDouble("beta"), o.getDouble("gamma_prune"), o.getDouble("beta_prune"))
    }

    private fun JSONArray.floats() = FloatArray(length()) { getDouble(it).toFloat() }

    @Test fun theSwipeIsResampledLikeTheReference() {
        for (f in fixtures) {
            val xs = f.getJSONArray("x"); val ys = f.getJSONArray("y"); val ts = f.getJSONArray("t")
            val pts = List(xs.length()) { SwipeDecoder.Point(xs.getDouble(it).toFloat(), ys.getDouble(it).toFloat(), ts.getLong(it)) }
            val got = SwipeDecoder.resample(pts)
            val want = f.getJSONArray("features").floats()
            for (i in want.indices) assertTrue(abs(got[i] - want[i]) < 1e-4, "${f.getString("word")} [$i] ${got[i]} vs ${want[i]}")
        }
    }

    @Test fun theSearchRanksWordsLikeTheReference() {
        var right = 0
        for (f in fixtures) {
            val flat = f.getJSONArray("logp").floats()
            val logp = Array(SwipeDecoder.T_OUT) { t -> FloatArray(27) { flat[t * 27 + it] } }
            val got = SwipeDecoder.search(logp, lexicon, params, 3).map { it.word }
            // the reference shows a node's commonest spelling, at that spelling's frequency; here, with no
            // apostrophe swiped, "its" is shown over "it's" (their frequencies are too close to assume
            // one) and weighed at its own 179, not 188, which puts "his" just ahead of it
            val want = f.getJSONArray("expect").let { a -> List(a.length()) { a.getString(it) } }.map { if (it == "it's") "his" else it }
            // the reference ranked against the 60,000-word list: the best word must still be its best;
            // the runners-up depend on the list's size (112,000 now) and how it writes names ("Sion")
            // (or the word swiped, where the reference missed it: its "soon" for a swiped "son" took the
            // length bonus for an o no swipe can show; voicebar-ehp.9)
            val swiped = got.firstOrNull()?.replace("'", "").equals(f.getString("word").replace("'", ""), ignoreCase = true)
            if (!swiped) assertEquals(want.first().lowercase(), got.first().lowercase(), f.getString("word"))
            if (swiped) right++
        }
        assertEquals(30, right, "the right word first")
    }

    /** Steps that clearly spell [letters] (one every 6 steps) and nothing (blank) everywhere else. */
    private fun spelled(letters: String) = Array(SwipeDecoder.T_OUT) { t ->
        FloatArray(27) { c -> if (c == SwipeDecoder.BLANK) -0.01f else -20f }.also { r ->
            if (t % 6 == 4 && t / 6 < letters.length) { r[letters[t / 6] - 'a'] = -0.01f; r[SwipeDecoder.BLANK] = -10f }
        }
    }

    @Test fun theApostropheSwipedPicksTheSpellingWithOneAndOtherwiseThePlainOne() {
        val lex = SwipeDecoder.Lexicon(sequenceOf("well" to 174, "we'll" to 120, "its" to 179, "it's" to 188,
            "dont" to 112, "don't" to 182, "lets" to 102, "let's" to 133, "wall" to 150))
        val p = SwipeDecoder.Params(0.5, 0.01, 0.7, 0.19, 1.27)
        fun top(s: String, apostrophe: Boolean) = SwipeDecoder.search(spelled(s), lex, p, 1, apostrophe).first()
        // not through the apostrophe: the plain spelling, unless the other is far commoner
        assertEquals("well", top("well", false).word)
        assertEquals("its", top("its", false).word)
        assertEquals("don't", top("dont", false).word)
        assertEquals("let's", top("lets", false).word)
        // through it: the one with an apostrophe, always
        assertEquals("we'll", top("well", true).word)
        assertEquals("it's", top("its", true).word)
        assertEquals("don't", top("dont", true).word)
        // the other spelling is kept beside it, and offered straight after it
        assertEquals("we'll", top("well", false).other)
        assertEquals(listOf("well", "we'll"), SwipeDecoder.spellings(listOf(top("well", false)), false).map { it.word })
        assertEquals(listOf("it's", "its"), SwipeDecoder.spellings(listOf(top("its", true)), true).map { it.word })
        // a word with one spelling has it either way
        val wall = SwipeDecoder.search(spelled("wall"), lex, p, 1, true).first()
        assertEquals("wall", wall.word)
        assertEquals(null, wall.other)
    }

    @Test fun aRareApostropheSpellingDoesntBorrowItsPlainTwinsFrequency() {
        // "is" and the stray "i's" share a node; "I'd" is its own. A swipe through the apostrophe that
        // reads a little more like s than d must still give "I'd": "i's" is weighed as the rare thing it is
        val lex = SwipeDecoder.Lexicon(sequenceOf("is" to 224, "i's" to 35, "id" to 106, "I'd" to 142))
        val logp = Array(SwipeDecoder.T_OUT) { t ->
            FloatArray(27) { c -> if (c == SwipeDecoder.BLANK) -0.01f else -20f }.also { r ->
                if (t == 4) { r['i' - 'a'] = -0.01f; r[SwipeDecoder.BLANK] = -10f }
                if (t == 10) { r['s' - 'a'] = -0.5f; r['d' - 'a'] = -1.2f; r[SwipeDecoder.BLANK] = -10f }
            }
        }
        val p = SwipeDecoder.Params(0.5949, 0.0134, 0.7271, 0.1902, 1.2727)
        assertEquals("I'd", SwipeDecoder.spellings(SwipeDecoder.search(logp, lex, p, 4, true), true).first().word)
    }

    @Test fun throughTheApostropheTheWordsWithOneComeFirst() {
        val found = listOf(SwipeDecoder.Candidate("front", 3.0), SwipeDecoder.Candidate("don't", 2.0, "dont"), SwipeDecoder.Candidate("dint", 1.0))
        assertEquals(listOf("don't", "dont", "front", "dint"), SwipeDecoder.spellings(found, true).map { it.word })
        assertEquals(listOf("front", "don't", "dont", "dint"), SwipeDecoder.spellings(found, false).map { it.word })
    }

    @Test fun theDetourToTheApostropheKeyIsCutAndTheCornersJoined() {
        val pts = mutableListOf<SwipeDecoder.Point>()
        var t = 0L
        fun line(x0: Float, y0: Float, x1: Float, y1: Float, steps: Int) {
            for (i in 1..steps) { t += 16; pts += SwipeDecoder.Point(x0 + (x1 - x0) * i / steps, y0 + (y1 - y0) * i / steps, t) }
        }
        pts += SwipeDecoder.Point(0f, 0f, 0)
        line(0f, 0f, 10f, 0f, 10)      // along the letters to a corner at (10, 0)
        line(10f, 0f, 0f, 20f, 10)     // straight down to the key at (0, 20)
        line(0f, 20f, 1f, 21f, 3)      // a wobble in the key
        line(1f, 21f, 12f, 1f, 10)     // straight back up to a corner at (12, 1)
        line(12f, 1f, 20f, 1f, 8)      // and on along the letters
        val inKey = pts.map { it.y >= 18f }
        val cut = SwipeDecoder.cutDetours(pts, inKey, 0.5f)
        assertTrue(cut.none { it.y > 1.01f }, "nothing of the trip down and back: ${cut.map { it.y }}")
        assertTrue(cut.any { it.x == 10f && it.y == 0f } && cut.any { it.x == 12f && it.y == 1f }, "the corners kept")
        assertEquals(20f, cut.last().x)
        // the time between the corners shrinks to the straight line's share of the detour
        val a = cut.indexOfFirst { it.x == 10f && it.y == 0f }
        assertTrue(cut[a + 1].t - cut[a].t < 100, "${cut[a + 1].t - cut[a].t} ms between the corners")
        assertTrue(cut.zipWithNext().all { (p, q) -> q.t >= p.t }, "time still runs forward")
        // a swipe that ends in the key just loses the trip there
        val end = pts.take(25)
        val endCut = SwipeDecoder.cutDetours(end, end.map { it.y >= 18f }, 0.5f)
        assertTrue(endCut.last().x == 10f && endCut.last().y == 0f, "ends at the corner: ${endCut.last().x}, ${endCut.last().y}")
    }

    @Test fun theDictionaryTreeKeepsTheCommonerSpellingAndSkipsApostrophes() {
        val lex = SwipeDecoder.Lexicon(sequenceOf("don't" to 200, "dont" to 10, "I" to 255, "café" to 50))
        // café isn't a to z: left out; "I" is a one-letter word
        assertTrue(lex.nodes > 4)
        // d, o, n, t clearly at steps 4, 10, 16, 22; nothing (blank) everywhere else
        val logp = Array(SwipeDecoder.T_OUT) { t ->
            FloatArray(27) { c -> if (c == SwipeDecoder.BLANK) -0.01f else -20f }.also { r ->
                if (t % 6 == 4 && t < 28) { r["dont"[t / 6] - 'a'] = -0.01f; r[SwipeDecoder.BLANK] = -10f }
            }
        }
        val p = SwipeDecoder.Params(0.5, 0.01, 0.7, 0.19, 1.27)
        assertEquals("don't", SwipeDecoder.search(logp, lex, p, 1).first().word)
    }
}
