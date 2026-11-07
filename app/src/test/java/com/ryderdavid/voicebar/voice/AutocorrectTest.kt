package com.ryderdavid.voicebar.voice

import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Autocorrect on space ([WordSuggester.correct]) against the real word list and a phone's QWERTY. */
@RunWith(RobolectricTestRunner::class)
class AutocorrectTest {
    private val s: WordSuggester by lazy {
        val lines = File("src/main/assets/words_en.txt").readLines().filter { it.contains('\t') }
        WordSuggester(lines.map { it.substringBefore('\t') }, freqs = IntArray(lines.size) { lines[it].substringAfter('\t').trim().toInt() })
    }

    // a 430-wide keyboard: keys 38 wide with 5 between, 46 tall with 8 between
    private val rows = listOf("qwertyuiop" to 0f, "asdfghjkl" to 0.5f, "zxcvbnm" to 1.5f)
    private val grid = KeyGrid(FloatArray(52).also { c ->
        for ((r, row) in rows.withIndex()) for ((i, ch) in row.second.let { off -> row.first.withIndex().map { it.index + off to it.value } }) {
            c[2 * (ch - 'a')] = 6f + 19f + i * 43f; c[2 * (ch - 'a') + 1] = 23f + r * 54f
        }
    }, 38f, 46f)
    private fun center(ch: Char) = ch.lowercaseChar().let { c -> Tap(grid.centers[2 * (c - 'a')], grid.centers[2 * (c - 'a') + 1]) }

    /** [typed] tapped dead center on each key, except where [aimed] differs: there, [toward] of the way from the typed key toward the aimed one. */
    private fun fix(typed: String, aimed: String = typed, toward: Float = 0.45f): String? {
        val taps = typed.mapIndexed { i, c ->
            val a = aimed.getOrNull(i)
            if (a == null || a == c || aimed.length != typed.length) center(c)
            else center(c).let { t -> center(a).let { u -> Tap(t.x + (u.x - t.x) * toward, t.y + (u.y - t.y) * toward) } }
        }
        return s.correct(typed, taps, grid)
    }

    @Test fun aLetterHitOnItsNeighborIsPutRight() {
        assertEquals("the", fix("thw", "the"))
        assertEquals("you", fix("yoi", "you"))
        assertEquals("hello", fix("hrllo", "hello"))
        assertEquals("work", fix("wprk", "work"))
        assertEquals("and", fix("ane", "and"), "'ane' is in the list, but rare")
        assertEquals("good", fix("giod", "good"))
    }

    @Test fun swappedExtraAndMissedLetters() {
        assertEquals("the", fix("teh"))
        assertEquals("because", fix("becuase"))
        assertEquals("because", fix("becaue"))
        assertNull(fix("thn"), "then or than: too close to call")
        assertEquals("would", fix("wouldd"))
    }

    @Test fun theCaseCarriesOver() {
        assertEquals("The", fix("Teh"))
    }

    @Test fun realWordsAndUnknownOnesAreLeftAlone() {
        for (w in listOf("the", "hello", "form", "from", "lol", "ok", "kubectl", "zxqv", "siona")) assertNull(fix(w), w)
    }

    @Test fun yourOwnWordsAreLeftAlone() {
        val own = WordSuggester(listOf("the"), freqs = intArrayOf(255))
        own.learn("thw"); own.learn("thw")
        assertNull(own.correct("thw", "thw".map { center(it) }, grid))
        val kept = WordSuggester(listOf("the"), freqs = intArrayOf(255))
        assertEquals("the", kept.correct("thw", "thw".map { center(it) }, grid))
        kept.keep("thw")
        assertNull(kept.correct("thw", "thw".map { center(it) }, grid), "put back once with ⌫: it's meant")
    }

    @Test fun aTapInTheMiddleOfAKeyIsTrustedUnlessTheWordsUnambiguous() {
        // "tine" and "makr": dead on n and r, so maybe meant; out toward m and e, time and make
        assertNull(fix("tine", "tine"))
        assertEquals("time", fix("tine", "time"))
        assertNull(fix("makr", "makr"))
        assertEquals("make", fix("makr", "make"))
        // "wjat" is nothing else, wherever j was hit
        assertEquals("what", fix("wjat", "wjat"))
    }

    /** A word model that likes [liked] by [by] over everything else. */
    private fun likes(liked: String, by: Float = 4.6f): (List<String>) -> FloatArray? = { c -> FloatArray(c.size) { if (c[it] == liked) 0f else -by } }

    /** Like [fix], with a word model. */
    private fun fixWith(lm: ((List<String>) -> FloatArray?)?, typed: String, aimed: String = typed, toward: Float = 0.45f, realWordsToo: Boolean = true): String? {
        val taps = typed.mapIndexed { i, c ->
            val a = aimed.getOrNull(i)
            if (a == null || a == c || aimed.length != typed.length) center(c)
            else center(c).let { t -> center(a).let { u -> Tap(t.x + (u.x - t.x) * toward, t.y + (u.y - t.y) * toward) } }
        }
        return s.correct(typed, taps, grid, lm, realWordsToo)
    }

    @Test fun withAWordModelARealWordCanBeASlip() {
        // "I'm not finding or": both taps out toward i and t, and the words before want "it"
        assertEquals("it", fixWith(likes("it"), "or", "it"))
        // taps squarely on o and r: meant, whatever the model thinks
        assertNull(fixWith(likes("it"), "or", "or"))
        // no words before, or no model: a real word stays
        assertNull(fixWith(likes("it"), "or", "it", realWordsToo = false))
        assertNull(fixWith(null, "or", "it"))
        // a model that only mildly prefers it isn't enough
        assertNull(fixWith(likes("it", by = 1f), "or", "it"))
    }

    @Test fun aRealWordOnlyLosesToASlipOfTheSameLength() {
        // "yours" and "your" are both meant: which depends on what comes after
        assertNull(fixWith(likes("your", by = 20f), "yours"))
        assertNull(fixWith(likes("thank", by = 20f), "thanks"))
    }

    @Test fun theModelPicksAmongTheWordsASlipCouldBe() {
        // "thn": then or than, too close to call by the taps alone; the words before decide
        assertEquals("than", fixWith(likes("than"), "thn"))
        assertEquals("then", fixWith(likes("then"), "thn"))
        // a model that can't say: as without one
        assertEquals("the", fixWith({ null }, "thw", "the"))
        assertNull(fixWith({ null }, "thn"))
    }

    @Test fun aWordPutBackIsKeptThroughASaveEvenWithAModel() {
        val one = WordSuggester(listOf("it", "or"), freqs = intArrayOf(218, 198))
        val taps = "or".map { c -> center(c).let { t -> center(if (c == 'o') 'i' else 't').let { u -> Tap(t.x + (u.x - t.x) * 0.45f, t.y + (u.y - t.y) * 0.45f) } } }
        assertEquals("it", one.correct("or", taps, grid, likes("it")))
        one.keep("or")
        val two = WordSuggester(listOf("it", "or"), freqs = intArrayOf(218, 198)).apply { load(one.save()) }
        assertNull(two.correct("or", taps, grid, likes("it")), "put back once with ⌫: it's meant")
    }

    @Test fun theTrailFollowsTheWordAsItsTypedAndEdited() {
        val trail = TapTrail()
        val (t1, t2, t3) = Triple(Tap(1f, 1f), Tap(2f, 2f), Tap(3f, 3f))
        trail.typed("", 't', t1); trail.typed("t", 'h', t2); trail.typed("th", 'w', t3)
        assertEquals(listOf(t1, t2, t3), trail.forWord("thw"))
        // ⌫ took the w, and e was typed
        trail.typed("th", 'e', t3)
        assertEquals(listOf(t1, t2, t3), trail.forWord("the"))
        // letters it never saw typed count as certain
        assertEquals(listOf(t1, t2, t3, null), trail.forWord("then"))
        // a new word starts afresh; one with no taps at all is nothing to go on
        assertNull(trail.forWord("swiped"))
        trail.typed("", 'a', t1)
        assertEquals(listOf(t1), trail.forWord("a"))
    }

    @Test fun onlyFieldsThatWantCorrectionsGetThem() {
        val text = android.text.InputType.TYPE_CLASS_TEXT
        kotlin.test.assertTrue(com.ryderdavid.voicebar.KeyFixes.autocorrects(text))
        kotlin.test.assertTrue(com.ryderdavid.voicebar.KeyFixes.autocorrects(text or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or android.text.InputType.TYPE_TEXT_VARIATION_SHORT_MESSAGE))
        for (v in listOf(android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD, android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
                android.text.InputType.TYPE_TEXT_VARIATION_URI, android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS))
            kotlin.test.assertFalse(com.ryderdavid.voicebar.KeyFixes.autocorrects(text or v), "$v")
        kotlin.test.assertFalse(com.ryderdavid.voicebar.KeyFixes.autocorrects(android.text.InputType.TYPE_CLASS_NUMBER))
    }
}
