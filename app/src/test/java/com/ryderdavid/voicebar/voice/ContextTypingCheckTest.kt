package com.ryderdavid.voicebar.voice

import org.junit.Test
import kotlin.test.*

class ContextTypingCheckTest {
    @Test fun clauseEvidenceIsJointAndAContradictoryClauseStillPreventsTheEdit() {
        val t = ContextTypingCheck.targets("It works even thought that is obvious ").first { it.word == "thought" }
        fun choose(secondGain: Float): String? {
            val m = object : WordLm {
                override val name = "joint phrase fixture"
                override fun close() {}
                override fun score(before: String, candidates: List<String>) = FloatArray(candidates.size) { i ->
                    when {
                        before == t.left -> if (candidates[i] == "though") -1f else -7f
                        candidates[i] == "that" -> if (" though " in before) -4f else -2f
                        candidates[i] == "is" -> if (" though " in before) -5f + secondGain else -5f
                        else -> -1f
                    }
                }
            }
            return ContextTypingCheck.choose(t, listOf("though"), m) { true }?.replacement
        }
        assertEquals("though", choose(5f))
        assertNull(choose(0f))
    }

    @Test fun overwhelmingPrefixAllowsNearNeutralClauseButNotContradictoryClause() {
        val t = ContextTypingCheck.targets("This is a test is the keyboard ").last { it.word == "is" }
        fun choose(lastLoss: Float): String? {
            val m = object : WordLm {
                override val name = "neutral clause fixture"
                override fun close() {}
                override fun score(before: String, candidates: List<String>) = FloatArray(candidates.size) { i ->
                    when {
                        before == t.left -> if (candidates[i] == "of") -1f else -9f
                        candidates[i] == "the" -> if (" test of " in before) -1f else -2f
                        else -> if (" test of " in before) -4f - lastLoss else -4f
                    }
                }
            }
            return ContextTypingCheck.choose(t, listOf("of"), m) { true }?.replacement
        }
        assertEquals("of", choose(1.2f))
        assertNull(choose(2f))
    }
    @Test fun shortGrammarRequiresClearPrefixWinnerEvenWhenFollowingNounFavorsRunnerUp() {
        val t = ContextTypingCheck.targets("This is a test is the keyboard ").last { it.word == "is" }
        fun choose(runnerPrior: Float, runnerRight: Float): String? {
            val m = object : WordLm {
                override val name = "competing function fixture"
                override fun close() {}
                override fun score(before: String, candidates: List<String>) = FloatArray(candidates.size) { i ->
                    if (before == t.left) when (candidates[i]) { "of" -> -1.5f; "by" -> runnerPrior; "to" -> -3.3f; else -> -9.3f }
                    else when { " test of " in before -> -6.5f; " test by " in before -> runnerRight; " test to " in before -> -8f; else -> -6.7f }
                }
            }
            return ContextTypingCheck.choose(t, listOf("of", "by", "to"), m) { true }?.replacement
        }
        assertEquals("of", choose(-5f, -5.2f))
        assertNull(choose(-3.5f, -5.9f), "ambiguous prefix still prevents correction")
        assertNull(choose(-5f, -4.8f), "near tied full clauses still prevent correction")
    }

    @Test fun shortFunctionWordsCanUseFinishedPhraseWithoutFinalSpace() {
        val known = setOf("This", "is", "a", "test", "of", "the", "keyboard")
        for (ending in listOf("keyboard", "keyboard ")) {
            val t = ContextTypingCheck.targets("This is a test is the $ending", known::contains).last { it.word == "is" }
            assertEquals("This is a test ", t.left)
            assertEquals(listOf("the", "keyboard"), t.right)
        }
        assertTrue(ContextTypingCheck.targets("This is a test is the keybo", known::contains).none { it.left == "This is a test " })
        assertTrue(ContextTypingCheck.targets("I am ready to go home", known::contains).none { it.word == "go" && it.right.size >= 2 })
        assertTrue(ContextTypingCheck.targets("This is a test IS the keyboard", known::contains).none { it.word == "IS" })
    }

    @Test fun twoEditFunctionSubstitutionsDoNotWidenLexicalOrNameEdits() {
        assertTrue(ContextTypingCheck.candidateFits("is", "of"))
        assertTrue(ContextTypingCheck.candidateFits("on", "at"))
        assertFalse(ContextTypingCheck.candidateFits("go", "by"))
        assertFalse(ContextTypingCheck.candidateFits("IS", "of"))
        assertFalse(ContextTypingCheck.candidateFits("Jo", "of"))
        val s = WordSuggester(listOf("is", "of", "the", "keyboard"))
        assertTrue("of" in s.contextCandidates("is", emptyList()))
        val t = ContextTypingCheck.targets("This is a test is the keyboard ").last { it.word == "is" }
        val m = object : WordLm {
            override val name = "function word fixture"
            override fun close() {}
            override fun score(before: String, candidates: List<String>) = FloatArray(candidates.size) { i ->
                if (before == "This is a test ") { if (candidates[i] == "of") -1f else -12f }
                else if (" test of " in before) -0.1f else -5f
            }
        }
        assertEquals("of", ContextTypingCheck.choose(t, listOf("of"), m) { true }?.replacement)
    }
    @Test fun decisiveFollowingClauseCanOvercomeSmallFrequencyPriorButNotAmbiguityOrNames() {
        fun choose(priorPenalty: Float = 1.2f, gain: Float = 4.8f, competing: Float = -8f, name: Boolean = false): String? {
            val t = ContextTypingCheck.targets("But my ${if (name) "Good" else "good"} I'm ready to leave ").first { it.word.equals("good", true) }
            val m = object : WordLm {
                override val name = "clause fixture"
                override fun close() {}
                override fun score(before: String, candidates: List<String>) = FloatArray(candidates.size) { i ->
                    if (before == "But my ") when (candidates[i].lowercase()) { "good" -> -6f; "god" -> -6f - priorPenalty; else -> -6f }
                    else if (candidates[i] == "I'm") when { " god " in before -> -10f + gain; " food " in before -> competing; else -> -10f }
                    else -1f
                }
            }
            return ContextTypingCheck.choose(t, listOf("god", "food"), m) { true }?.replacement
        }
        assertEquals("god", choose())
        assertNull(choose(priorPenalty = 3f))
        assertNull(choose(gain = 2.2f))
        assertNull(choose(competing = -5.3f))
        assertNull(choose(name = true))
    }
    @Test fun continuousSentenceKeepsEarlierWordsEligibleAndChecksDependOnRightContext() {
        val sentence = "But my good I'm ready to be done with this"
        val t = ContextTypingCheck.targets(sentence).first { it.word == "good" }
        assertEquals(listOf("I'm", "ready", "to"), t.right)
        assertEquals("But my ", t.left)
        val later = ContextTypingCheck.targets("$sentence tomorrow").first { it.word == "good" }
        assertEquals(t.checkKey, later.checkKey, "typing farther ahead must not rescore unchanged context")
        val changed = ContextTypingCheck.targets("But my good friend is ready to leave ").first { it.word == "good" }
        assertNotEquals(t.checkKey, changed.checkKey)
    }
    @Test fun shortMisspellingAtSentenceTailUsesKnownFollowingWord() {
        val known = setOf("I", "am", "ready", "to", "go", "home")
        for (text in listOf("I am soooooo ready to fo home", "I am soooooo ready to fo home ")) {
            val t = ContextTypingCheck.targets(text, known::contains).firstOrNull { it.word == "fo" }
            assertNotNull(t)
            assertEquals(listOf("home"), t.right)
            assertEquals("I am soooooo ready to ", t.left)
        }
        assertTrue(ContextTypingCheck.targets("I am ready to fo h", known::contains).none { it.word == "fo" })
        assertTrue(ContextTypingCheck.targets("I am ready to go home", known::contains).none { it.word == "go" })
        assertTrue(ContextTypingCheck.targets("I am ready to Fo home", known::contains).none { it.word == "Fo" })
        assertTrue(ContextTypingCheck.targets("I am ready to fo home", known = { it in known || it == "fo" }).none { it.word == "fo" })
    }

    @Test fun shortWordCandidatesIncludeAdjacentLetterRepairs() {
        val s = WordSuggester(listOf("fo", "go", "for", "to", "of"), spelling = listOf("go", "for", "to", "of"))
        assertFalse(s.known("fo"))
        assertTrue("go" in s.contextCandidates("fo", emptyList()))
    }
    private fun target(text: String, word: String = "massage") = ContextTypingCheck.targets(text).first { it.word == word }
    private fun model(right: Map<String, Float>, prior: Float = -1f) = object : WordLm {
        override val name = "fixture"
        override fun score(before: String, candidates: List<String>) = FloatArray(candidates.size) {
            if (before.endsWith("a ")) prior else right.entries.firstOrNull { " ${it.key} " in before }?.value ?: -5f
        }
        override fun close() {}
    }

    @Test fun requiresTwoFinishedFollowingWordsAndNeverEditsTheCurrentWord() {
        assertTrue(ContextTypingCheck.targets("Please send a massage to th").none { it.word == "massage" })
        val t = target("Please send a massage to the team")
        assertEquals(listOf("to", "the"), t.right)
        assertEquals(" to the team", t.after)
    }

    @Test fun correctsOnlyWhenBothSidesStronglySupportSmallChange() {
        val t = target("Please send a massage to the team ")
        assertEquals("message", ContextTypingCheck.choose(t, listOf("message"), model(mapOf("message" to -0.1f)), { true })?.replacement)
        assertNull(ContextTypingCheck.choose(t, listOf("message"), model(mapOf("massage" to -0.1f)), { true }))
        assertNull(ContextTypingCheck.choose(t, listOf("message"), model(mapOf("message" to -4f)), { true }))
    }

    @Test fun neverRewritesOrUsesLiteralInput() {
        for (text in listOf("Please send a massage to example.com ", "Please send a massage to user_name ",
            "Please send a 'massage' to the team ", "Please send a massage to @someone ")) {
            assertTrue(ContextTypingCheck.targets(text).none {
                ContextTypingCheck.protectedSpan(text, it.start, it.end) ||
                    it.rightStarts.indices.any { n -> ContextTypingCheck.protectedSpan(text, it.rightStarts[n], it.rightStarts[n] + it.right[n].length) }
            })
        }
        val t = target("Please send a massage to the team ")
        assertNull(ContextTypingCheck.choose(t, listOf("longer rewritten message", "email"), model(mapOf("email" to 0f)), { true }))
        assertNull(ContextTypingCheck.choose(t, listOf("message"), model(mapOf("message" to 0f)), { false }))
    }

    @Test fun ambiguousAlternativesAreLeftAlone() {
        val t = target("Please send a massage to the team ")
        assertNull(ContextTypingCheck.choose(t, listOf("message", "massages"), model(mapOf("message" to -0.1f, "massages" to -0.1f)), { true }))
    }

    @Test fun namesNeedStrongerEvidenceAndKeepTheirCase() {
        val t = target("Please open Maps on the phone ", "Maps")
        val m = object : WordLm {
            override val name = "name fixture"
            override fun score(before: String, candidates: List<String>) = FloatArray(candidates.size) {
                when { before.endsWith("open ") -> -1f; " Mars " in before -> -0.1f; else -> -6f }
            }
            override fun close() {}
        }
        assertEquals("Mars", ContextTypingCheck.choose(t, listOf("Mars"), m, { true })?.replacement)
    }
}
