package com.ryderdavid.voicebar.voice

import com.ryderdavid.voicebar.KeyFixes
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class WordSuggesterTest {
    private val words = listOf("the", "to", "and", "that", "this", "they", "there", "then", "thanks", "I", "I'm", "John", "running", "run")
    private val frequencies = IntArray(words.size) { 255 - it * 5 }

    @Test fun commonWordsFinishThePrefixMostCommonFirst() {
        val s = WordSuggester(words, freqs = frequencies)
        assertEquals(listOf("the", "that", "this"), s.suggest("th"))
        assertEquals(emptyList(), s.suggest(""))
        assertEquals(listOf("running"), s.suggest("run"), "the word itself isn't offered back")
    }

    @Test fun theCaseYouStartedInCarriesOver() {
        val s = WordSuggester(words, freqs = frequencies)
        assertEquals(listOf("The", "That", "This"), s.suggest("Th"))
        assertEquals(listOf("THE", "THAT", "THIS"), s.suggest("TH"))
        assertEquals("I'm", s.suggest("i").first(), "a word's own capitals stay")
        assertEquals(listOf("John"), s.suggest("jo"))
    }

    @Test fun yourOwnWordsComeFirst() {
        val s = WordSuggester(words, extra = { listOf("Thalia") }, freqs = frequencies)
        s.learn("thanks"); s.learn("thanks"); s.learn("thermos")
        assertEquals(listOf("thanks", "Thalia", "the"), s.suggest("th"), "passive unknown spellings do not become dictionary entries")
        s.keep("thermos")
        assertTrue("thermos" in s.suggest("th"), "explicitly kept spellings are eligible")
        val again = WordSuggester(words).apply { load(s.save()) }
        assertEquals("thanks", again.suggest("th").first(), "what's learned is saved")
    }

    @Test fun oneUndoHoldsAWordForNowAndTwoKeepIt() {
        val list = listOf("right", "the", "laptop")
        val s = WordSuggester(list, freqs = intArrayOf(200, 255, 150))
        assertEquals(false, s.undone("roght", "right"), "once: left alone for now")
        assertTrue(s.explicitlyKept("roght"))
        val later = WordSuggester(list, freqs = intArrayOf(200, 255, 150)).apply { load(s.save()) }
        assertTrue(!later.explicitlyKept("roght"), "after a restart, corrected again")
        assertEquals(true, later.undone("roght", "right"), "put back a second time: kept for good")
        assertTrue(WordSuggester(list, freqs = intArrayOf(200, 255, 150)).apply { load(later.save()) }.explicitlyKept("roght"))
    }

    @Test fun keptSlipsOfCommonWordsAreDropped() {
        val list = listOf("right", "the", "laptop")
        val s = WordSuggester(list, freqs = intArrayOf(200, 255, 150))
        s.keep("roght"); s.keep("laotop"); s.keep("xyzzy"); s.keep("1st")
        assertEquals(listOf("1st", "laotop", "roght"), s.dropSlipKeeps())
        assertTrue(s.explicitlyKept("xyzzy"), "a made-up word that isn't near a common one stays")
    }

    @Test fun theWordAtTheCursor() {
        assertEquals("runn", WordSuggester.currentWord("I'm runn"))
        assertEquals("don't", WordSuggester.currentWord("I don't"))
        assertEquals("", WordSuggester.currentWord("Done. "))
        assertEquals("", WordSuggester.currentWord(null))
    }

    @Test fun missingApostrophesAndALoneIAreFixed() {
        assertEquals("I", KeyFixes.fix("i"))
        assertEquals("don't", KeyFixes.fix("dont"))
        assertEquals("Don't", KeyFixes.fix("Dont"))
        assertEquals("I'M", KeyFixes.fix("IM"))
        assertNull(KeyFixes.fix("ill"), "a word on its own")
        assertNull(KeyFixes.fix("I"))
        assertTrue(KeyFixes.fix("wont") == null && KeyFixes.fix("lets") == null && KeyFixes.fix("were") == null)
    }

    @Test fun aLetterRightAfterASwipedWordStartsTheNextWord() {
        val w = WordSuggester
        assertTrue(w.spaceAfterSwipe("I said hello", "hello", "t"))
        assertTrue(w.spaceAfterSwipe("Hello", "Hello", "2"))
        assertTrue(!w.spaceAfterSwipe("I said hello", "hello", ","), "punctuation follows the word")
        assertTrue(!w.spaceAfterSwipe("I said hello", "hello", "'"))
        assertTrue(!w.spaceAfterSwipe("I said hell", "hello", "o"), "⌫ since: still the same word")
        assertTrue(!w.spaceAfterSwipe("I said hello ", "hello", "t"), "a space already")
        assertTrue(!w.spaceAfterSwipe("I said hello", null, "t"), "typed, not swiped")
    }

    @Test fun backspaceRightAfterASwipeTakesTheWholeWordBack() {
        val w = WordSuggester
        kotlin.test.assertEquals(6, w.swipeToDelete(" hello", " hello"), "the word and the space the swipe put before it")
        kotlin.test.assertEquals(5, w.swipeToDelete("Hello", "Hello"), "at the start of the field, no space")
        kotlin.test.assertEquals(0, w.swipeToDelete(" hell", " hello"), "the text changed since: one letter")
        kotlin.test.assertEquals(0, w.swipeToDelete(" hello", null), "typed, not swiped")
        kotlin.test.assertEquals(0, w.swipeToDelete(null, " hello"), "nothing readable")
    }

    @Test fun theNextLettersOddsComeFromHowCommonEachWordIs() {
        val list = listOf("the", "they", "three", "throw", "quick", "quiet", "I'm")
        val s = WordSuggester(list, freqs = intArrayOf(255, 220, 180, 160, 150, 140, 200))
        val th = s.nextLetters("Th")!!
        assertEquals(1f, th.sum(), 0.001f)
        assertTrue(th['e' - 'a'] > 10 * th['r' - 'a'], "the and they far outweigh three and throw")
        assertTrue(th['r' - 'a'] > 0f)
        assertEquals(0f, th['a' - 'a'])
        assertEquals(1f, s.nextLetters("q")!!['u' - 'a'], 0.001f)
        assertNull(s.nextLetters("i"), "only an apostrophe comes next: no letter's odds")
        assertNull(s.nextLetters("zq"), "no word starts that way: by place alone")
        assertNull(s.nextLetters("throw"), "a whole word with nothing after it")
        val start = s.nextLetters("")!!
        assertTrue(start['t' - 'a'] > start['q' - 'a'])
    }

    @Test fun yourOwnWordsCountInTheNextLettersOdds() {
        val s = WordSuggester(listOf("the"), extra = { listOf("Zelda") }, freqs = intArrayOf(255))
        assertEquals(1f, s.nextLetters("ze")!!['l' - 'a'], 0.001f, "the dictionary's words")
        assertNull(s.nextLetters("xy"))
        s.learn("xylophone")
        assertNull(s.nextLetters("xy"), "typing an unknown spelling does not bless it")
        s.keep("xylophone")
        assertEquals(1f, s.nextLetters("xy")!!['l' - 'a'], 0.001f, "explicitly kept words contribute")
        val before = s.nextLetters("")!!['x' - 'a']
        s.learn("xylophone")
        assertTrue(s.nextLetters("")!!['x' - 'a'] > before, "more, the more you type them")
    }
}
