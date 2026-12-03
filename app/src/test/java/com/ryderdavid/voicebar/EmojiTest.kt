package com.ryderdavid.voicebar

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EmojiTest {
    private val set by lazy { EmojiSet.parse(File("src/main/assets/emoji/emoji.tsv").readLines().asSequence()) }

    @Test fun theListHasGboardsGroupsInOrder() {
        assertEquals(listOf("smileys", "people", "animals", "food", "activities", "travel", "objects", "symbols", "flags"), set.groups.map { it.id })
        assertTrue(set.groups.all { it.emoji.size > 40 }, "each group well filled")
        assertTrue(set.find("👍")!!.tones && !set.find("😂")!!.tones)
    }

    @Test fun searchFindsByNameAndByOurWords() {
        assertEquals("😂", set.search("lol").first().text)
        assertTrue(set.search("thumbs up").any { it.text == "👍" })
        assertTrue(set.search("pizza").any { it.text == "🍕" })
        assertTrue(set.search("zzqx").isEmpty())
        val hearts = set.search("heart").map { it.text }
        assertTrue(hearts.indexOf("❤️") in 0 until hearts.indexOf("🥰"), "a whole word before a word's start: $hearts")
        assertEquals(hearts.distinct(), hearts, "each emoji once")
    }

    @Test fun skinTonesGoAfterTheFirstCharacterInPlaceOfTheVariationSelector() {
        assertEquals("👍🏽", EmojiTones.apply("👍", 3))
        assertEquals("✌🏿", EmojiTones.apply("✌️", 5))
        assertEquals("👍", EmojiTones.apply("👍", 0))
        assertEquals(3, EmojiTones.of("👍🏽"))
        assertEquals("👍", EmojiTones.base("👍🏽"))
        assertEquals(set.find("👍"), set.find("👍🏽"), "a toned emoji is found as its base")
    }

    @Test fun recentsAreNewestFirstWithoutRepeatsAndTonesAreRememberedPerEmoji() {
        val store = HashMap<String, String>()
        val m = EmojiMemory({ store[it] }, { k, v -> store[k] = v })
        m.used("😂"); m.used("👍🏽"); m.used("😂")
        assertEquals(listOf("😂", "👍🏽"), m.recent())
        repeat(40) { m.used("x$it") }
        assertEquals(EmojiMemory.MAX_RECENT, m.recent().size)
        m.setTone("👍", 4); m.setTone("👋", 2)
        assertEquals(4, m.tone("👍")); assertEquals(2, m.tone("👋")); assertEquals(0, m.tone("🙏"))
        m.setTone("👍", 0)
        assertEquals(0, m.tone("👍"))
    }
}
