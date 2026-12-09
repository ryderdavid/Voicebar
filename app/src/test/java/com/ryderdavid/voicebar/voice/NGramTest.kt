package com.ryderdavid.voicebar.voice

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NGramTest {
    @Test fun aWordThatFollowedBeforeEarnsABonusAndNothingElseDoes() {
        val n = NGram()
        repeat(3) { n.learn("on", "my", "way") }
        assertTrue(n.boost("on", "my", "way") > n.boost(null, "my", "way") - 0.01f)
        assertTrue(n.boost("on", "my", "way") > 1f)
        assertEquals(0f, n.boost("on", "my", "birthday"), "unseen: no penalty, no bonus")
        assertEquals(0f, n.boost("on", null, "way"))
    }

    @Test fun nextWordsComeFromTheHabitsBestFirst() {
        val n = NGram()
        repeat(4) { n.learn("on", "my", "way") }
        n.learn("on", "my", "own")
        assertEquals("way", n.predict("on", "my", 3).first().first)
        assertTrue(n.predict("in", "my", 3).any { it.first == "way" }, "the pair alone still answers once seen enough")
        assertTrue(n.predict("on", "the", 3).isEmpty(), "nothing seen: nothing offered")
        // one lone pair is a guess, not a habit
        val once = NGram(); once.learn(null, "hello", "there")
        assertTrue(once.predict(null, "hello", 3).isEmpty())
    }

    @Test fun savedHabitsComeBack() {
        val f = File.createTempFile("ngram", ".txt")
        val n = NGram(f)
        repeat(3) { n.learn("see", "you", "soon") }
        n.save()
        val again = NGram(f); again.load()
        assertEquals("soon", again.predict("see", "you", 1).first().first)
        f.delete()
    }

    @Test fun oldHabitsFadeWhenThereAreTooMany() {
        val n = NGram()
        for (i in 0..45_000) n.learn("a", "b", "w$i")
        assertTrue(n.size() < 45_000, "decayed: ${n.size()}")
    }
}
