package com.ryderdavid.voicebar.voice

import org.junit.Assume.assumeTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The word models' own parts that run without ExecuTorch: hashing, vocabulary, context, tokens. */
@RunWith(RobolectricTestRunner::class)
class WordModelTest {
    @Test fun wyhashMatchesTheReference() {
        // from FUTO's library's wyhash, compiled and run on these words
        val expected = listOf(
            "" to "1471106076447886454", "a" to "1336536464068998331", "ab" to "15343311779450632941", "abc" to "6964467373594007166",
            "inc" to "14814778406951668489", "mysekf" to "7555449719217371264", "hello" to "66478811968527032",
            "sixteen_letters!" to "10856372655194034921", "seventeen_letters" to "15201339907256371291",
            "this word is exactly forty-eight bytes long!!!!!" to "16286134202870246080",
            "this one is longer than forty-eight bytes, so it takes the long path through" to "12118473087805338552",
            "café" to "14450943306113560399", "naïve" to "17444863898156551615",
        )
        for ((w, h) in expected) assertEquals(h, Wyhash.hash(w.toByteArray()).toULong().toString(), w)
    }

    @Test fun wordsOutsideTheVocabularyShareTwoBuckets() {
        val v = FutoContextLm.Vocab(listOf("the", "I", "I'm"), 32768)
        assertContentEquals(intArrayOf(13499, 11346), v.buckets("inc", 32768))
        assertContentEquals(intArrayOf(2839, 30519), v.buckets("mysekf", 32768))
        assertContentEquals(intArrayOf(29627, 15008), v.buckets("naïve", 32768))
    }

    @Test fun vocabularyIdsCountFromOneAndFallBackToLowercase() {
        val v = FutoContextLm.Vocab(listOf("the", "I", "I'm"), 32768)
        assertEquals(1, v.id("the"))
        assertEquals(2, v.id("I"))
        assertEquals(2, v.id("i"))
        assertEquals(3, v.id("i'm"))
        assertEquals(32768, v.id("kubectl"))
    }

    @Test fun anEmbeddingScoresByDotProductAndBias() {
        val v = FutoContextLm.Vocab(listOf("a", "b"), 3)
        // two dimensions: ids 0..2 exact (0 is the empty place), and 4 buckets
        val e = FutoContextLm.Embeddings(2, floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f), floatArrayOf(0f, 0.5f, -0.5f),
            FloatArray(8) { 1f }, FloatArray(4) { 0.25f })
        val h = floatArrayOf(2f, 3f)
        assertEquals(2.5f, e.score(h, v, "a"))
        assertEquals(2.5f, e.score(h, v, "b"))
        // an unknown word: its two buckets' embeddings and biases, summed
        assertEquals(2 * (5f + 0.25f), e.score(h, v, "zzz"))
    }

    @Test fun theLastWordsOfTheContext() {
        assertEquals(listOf("i'm", "not", "finding"), WordLm.lastWords("I'm not finding ", 16))
        assertEquals(listOf("finding"), WordLm.lastWords("I’m not, finding", 1))
        assertEquals(listOf("call", "me", "at", "pm"), WordLm.lastWords("Call me at 12:30pm.", 16))
        assertEquals(emptyList(), WordLm.lastWords("  ", 16))
    }

    @Test fun smolReadsFromASentenceStartAndLeavesTheSpaceToTheWord() {
        assertEquals("I'm not finding" to true, SmolLm.contextOf("I'm not finding "))
        assertEquals("" to false, SmolLm.contextOf(""))
        assertEquals("Hi\n" to false, SmolLm.contextOf("Hi\n"))
        val long = "First sentence here. " + "word ".repeat(70) + "Last one. And now "
        val (text, space) = SmolLm.contextOf(long)
        assertTrue(space)
        assertTrue(text.length <= 320, "${text.length}")
        // it starts at a sentence's start, so it starts the same way as the next word's
        assertEquals("And now", text)
        assertEquals(SmolLm.contextOf(long + "then ").first.substringBefore(" then"), text.substringBefore(" then"))
    }

    @Test fun logSoftmaxAddsUpToOne() {
        val l = SmolLm.logSoftmax(floatArrayOf(1f, 2f, 3f, -100f))
        assertEquals(1.0, l.sumOf { Math.exp(it.toDouble()) }, 1e-5)
        assertTrue(l[2] > l[1] && l[1] > l[0])
    }

    @Test fun gpt2PiecesWithDigitsAlone() {
        val t = BpeTokenizer(emptyMap(), emptyList())
        assertEquals(listOf("I", "'m", " not", " finding", " it", ","), t.pieces("I'm not finding it,"))
        assertEquals(listOf("at", " ", "1", "2", ":", "3", "0", "pm"), t.pieces("at 12:30pm"))
        assertEquals(listOf(" ", " two", " ", " spaces", "\n", "new"), t.pieces("  two  spaces\nnew"))
    }

    @Test fun bpeMergesByRank() {
        // a toy vocabulary: "Ġ" is GPT-2's stand-in for a space
        val vocab = listOf("Ġ", "i", "t", "Ġi", "Ġit", "o", "r", "or").withIndex().associate { it.value to it.index }
        val t = BpeTokenizer(vocab, listOf("Ġ" to "i", "Ġi" to "t", "o" to "r"))
        assertContentEquals(intArrayOf(4), t.encode(" it"))
        assertContentEquals(intArrayOf(0, 7), t.encode(" or"))
        assertContentEquals(intArrayOf(1, 2), t.encode("it"))
    }

    /** Against SmolLM2's real tokenizer, when it's at VOICEBAR_SMOL_TOKENIZER (it's 2 MB, so not in the repo). */
    @Test fun smolTokenizerMatchesHuggingFaces() {
        val path = System.getenv("VOICEBAR_SMOL_TOKENIZER")
        assumeTrue(path != null && File(path).exists())
        val t = BpeTokenizer.fromJson(File(path!!).readText())
        val expected = mapOf(
            "Hello world" to intArrayOf(19556, 905),
            " it" to intArrayOf(357),
            " I'm" to intArrayOf(339, 5248),
            "I'm not finding it to be very effective, as you can see!" to intArrayOf(57, 5248, 441, 4212, 357, 288, 325, 1035, 2430, 28, 347, 346, 416, 963, 17),
            " mysekf" to intArrayOf(957, 313, 91, 86),
            "Call me at 5551234 or 12:30pm." to intArrayOf(12800, 549, 418, 216, 37, 37, 37, 33, 34, 35, 36, 355, 216, 33, 34, 42, 35, 32, 11043, 30),
            "  two  spaces\nnew line" to intArrayOf(216, 827, 216, 5600, 198, 2241, 1761),
            "café naïve résumé" to intArrayOf(83, 1939, 2756, 15486, 46494, 412, 2756, 5422, 2756),
            " don’t" to intArrayOf(1326, 417, 100),
            "emoji 😀 ok" to intArrayOf(391, 33777, 40303, 218, 10907),
            "URL https://x.co/a?b=1" to intArrayOf(14492, 5141, 1742, 104, 30, 1881, 31, 81, 47, 82, 45, 33),
        )
        for ((text, ids) in expected) assertContentEquals(ids, t.encode(text), text)
    }
}
