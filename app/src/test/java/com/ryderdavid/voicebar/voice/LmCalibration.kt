package com.ryderdavid.voicebar.voice

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.random.Random
import kotlin.test.Test

/**
 * A tool, not a test (it runs only with VOICEBAR_LM_CAL set): types [SENTENCES] with taps scattered
 * around each key the way thumbs scatter, and sees what autocorrect makes of each word, with and
 * without a word model, to tune [WordSuggester]'s margins.
 *
 *   VOICEBAR_LM_CAL=record:<asks.json>   writes every list of words autocorrect asks a model to weigh
 *   (score them with the models in Python, into <scores.json>: {"futo": {key: score}, "smol": {...}})
 *   VOICEBAR_LM_CAL=eval:<scores.json>   prints how many slips each model puts right, and how many
 *                                        words typed right it changes
 */
@RunWith(RobolectricTestRunner::class)
class LmCalibration {
    private val s: WordSuggester by lazy {
        val lines = File("src/main/assets/words_en.txt").readLines().filter { it.contains('\t') }
        WordSuggester(lines.map { it.substringBefore('\t') }, freqs = IntArray(lines.size) { lines[it].substringAfter('\t').trim().toInt() })
    }
    private val rows = listOf("qwertyuiop" to 0f, "asdfghjkl" to 0.5f, "zxcvbnm" to 1.5f)
    private val grid = KeyGrid(FloatArray(52).also { c ->
        for ((r, row) in rows.withIndex()) for ((i, ch) in row.second.let { off -> row.first.withIndex().map { it.index + off to it.value } }) {
            c[2 * (ch - 'a')] = 6f + 19f + i * 43f; c[2 * (ch - 'a') + 1] = 23f + r * 54f
        }
    }, 38f, 46f)

    private fun nearest(t: Tap): Char = ('a'..'z').minBy { c -> val dx = t.x - grid.centers[2 * (c - 'a')]; val dy = t.y - grid.centers[2 * (c - 'a') + 1]; dx * dx + dy * dy }

    /** A word as typed, and its taps: scattered by [spread] of a key's size around each key's middle. */
    private fun type(word: String, rnd: Random, spread: Float): Pair<String, List<Tap>> {
        val taps = word.map { ch ->
            val c = ch.lowercaseChar()
            Tap(grid.centers[2 * (c - 'a')] + rnd.gauss() * spread * 43f, grid.centers[2 * (c - 'a') + 1] + rnd.gauss() * spread * 54f)
        }
        return taps.map { nearest(it) }.joinToString("") to taps
    }
    private fun Random.gauss(): Float { var u: Double; do u = nextDouble() while (u == 0.0); return (Math.sqrt(-2 * Math.log(u)) * Math.cos(2 * Math.PI * nextDouble())).toFloat() }

    private class Case(val context: String, val meant: String, val typed: String, val taps: List<Tap>)

    private fun cases(): List<Case> {
        val rnd = Random(7)
        val out = ArrayList<Case>()
        for (spread in listOf(0.22f, 0.30f)) for (sentence in SENTENCES) {
            val words = sentence.split(' ')
            for ((i, raw) in words.withIndex()) {
                val w = raw.trim(',', '.', '?', '!')
                if (w.length < 2 || w.any { it !in 'a'..'z' && it !in 'A'..'Z' }) continue
                val (typed, taps) = type(w, rnd, spread)
                out += Case(words.take(i).joinToString(" ").let { if (it.isEmpty()) it else "$it " }, w.lowercase(), typed, taps)
            }
        }
        return out
    }

    private fun key(ctx: String, w: String) = "$ctx\u0001$w"

    @Test fun run() {
        val mode = System.getenv("VOICEBAR_LM_CAL")
        assumeTrue(mode != null)
        val (what, path) = mode!!.substringBefore(':') to mode.substringAfter(':')
        val cases = cases()
        if (what == "record") {
            val asks = JSONArray()
            for (c in cases) s.correct(c.typed, c.taps, grid, { cands -> asks.put(JSONObject().put("context", c.context).put("words", JSONArray(cands))); FloatArray(cands.size) }, WordLm.lastWords(c.context, 1).isNotEmpty())
            File(path).writeText(asks.toString())
            println("recorded ${asks.length()} asks from ${cases.size} words")
            return
        }
        val scores = JSONObject(File(path).readText())
        fun report(name: String, lm: ((Case) -> ((List<String>) -> FloatArray?))?) {
            var slips = 0; var fixed = 0; var wrongFix = 0; var right = 0; var broken = 0
            val brokenEx = ArrayList<String>(); val missedEx = ArrayList<String>()
            for (c in cases) {
                val got = (s.correct(c.typed, c.taps, grid, lm?.invoke(c), WordLm.lastWords(c.context, 1).isNotEmpty()) ?: c.typed).lowercase()
                if (c.typed == c.meant) { right++; if (got != c.meant) { broken++; if (brokenEx.size < 12) brokenEx += "${c.meant}→$got" } }
                else { slips++; if (got == c.meant) fixed++ else if (got != c.typed) wrongFix++ else if (missedEx.size < 12) missedEx += "${c.typed}(${c.meant})" }
            }
            println("%-6s slips %d: fixed %d (%.0f%%), changed wrongly %d · typed right %d: broken %d (%.1f%%)".format(name, slips, fixed, 100.0 * fixed / slips, wrongFix, right, broken, 100.0 * broken / right))
            println("        broken: $brokenEx")
            println("        missed: $missedEx")
        }
        report("plain", null)
        for (m in listOf("futo", "smol")) {
            val table = scores.optJSONObject(m) ?: continue
            report(m) { c -> { cands -> FloatArray(cands.size) { i -> table.optDouble(key(c.context, cands[i]), Double.NaN).toFloat() }.takeIf { a -> a.none { it.isNaN() } } } }
        }
    }

    companion object {
        /** Everyday messages, the kind typed on a phone. */
        val SENTENCES = listOf(
            "I'm not finding it to be very effective as you can see",
            "Did you ever implement autocorrect",
            "I will test it myself since you are not going to be able to do it",
            "Can you pick up some milk on the way home",
            "I think we should leave around six if we want to make it in time",
            "Thanks for letting me know, I will call you back in a bit",
            "What time does the meeting start tomorrow morning",
            "Sorry I missed your call, I was in the shower",
            "Let me know when you get there so I know you made it safe",
            "We are running a little late but should be there soon",
            "Do you want to grab lunch later this week",
            "The kids are already asleep so come in quietly",
            "I sent you the file, let me know if it works for you",
            "Can you check if the oven is off before you leave",
            "That sounds great, see you on Saturday",
            "I need to finish this report before the end of the day",
            "Have you seen my keys anywhere, I can not find them",
            "Please remember to feed the dog before you go to bed",
            "It was really nice to see you again last night",
            "I am going to the store, do you need anything",
            "Just landed, will text you when I get my bags",
            "My phone is about to die so I will talk to you later",
            "The weather is supposed to be nice this weekend",
            "Could you send me the address of the restaurant",
            "I have been trying to reach you all day",
            "Happy birthday, I hope you have a wonderful day",
            "He said he would be home by eight but he is not here yet",
            "Are we still on for dinner tonight or should we move it",
            "I forgot to bring my charger, can I borrow yours",
            "This is the best pizza I have had in a long time",
            "She told me the game was canceled because of the rain",
            "I will be working from home on Friday",
            "Did you remember to pay the electric bill this month",
            "We should plan a trip somewhere warm this winter",
            "Can you believe how fast this year went by",
            "I left the package by the front door",
            "Let me know what you think about the new design",
            "Our flight got delayed again so we will be late",
            "I was thinking we could watch a movie tonight",
            "Make sure you lock the door when you leave",
        )
    }
}
