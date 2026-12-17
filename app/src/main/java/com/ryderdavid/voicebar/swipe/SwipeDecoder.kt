package com.ryderdavid.voicebar.swipe

import com.ryderdavid.voicebar.tuning.T

import kotlin.math.exp
import kotlin.math.ln1p
import kotlin.math.max
import kotlin.math.pow

/**
 * Swipe typing's arithmetic, kept pure so it can be tested: the swipe resampled the way FUTO Swipe's
 * encoder expects it, and a beam search over the dictionary that turns the models' per-step letter
 * probabilities into words. Written from the FUTO Swipe technical report (arXiv 2606.25247: §2.1,
 * §4.1, Eq. 3, appendices B and J) and the model card; FUTO's own decoder library isn't used.
 *
 * The models' output is CTC: at each of 32 steps, a log-probability for each of the 26 letters (a to
 * z) and for "nothing here" (blank). A word's probability adds up every way its letters can be laid
 * along those steps, with blanks between and repeats collapsed. The search follows the dictionary's
 * tree, so only real words (and their beginnings) are ever considered.
 */
object SwipeDecoder {
    /** Points the encoder takes, and the steps it gives back. */
    const val T_IN = 64
    const val T_OUT = 32
    const val LETTERS = 26
    const val BLANK = 26
    const val MAX_KEYS = 64

    /** A point of the swipe, in the keyboard frame ([0, 1] across the letter rows), at [t] milliseconds. */
    class Point(val x: Float, val y: Float, val t: Long)

    /**
     * The swipe as the encoder takes it: resampled in time at 60 Hz, then to [T_IN] evenly spaced
     * points by linear interpolation. Returned as [x0..x63, y0..y63] (the [1, 2, 64] input).
     */
    fun resample(points: List<Point>): FloatArray {
        require(points.isNotEmpty())
        var xs = DoubleArray(points.size) { points[it].x.toDouble() }
        var ys = DoubleArray(points.size) { points[it].y.toDouble() }
        val ts = DoubleArray(points.size) { (points[it].t - points[0].t).toDouble() }
        val dur = ts.last()
        if (dur > 1e-3) {
            val n60 = max(2, (dur / (1000.0 / 60.0)).roundHalfEven().toInt() + 1)
            val tt = DoubleArray(n60) { dur * it / (n60 - 1) }
            xs = DoubleArray(n60) { interp(tt[it], ts, xs) }
            ys = DoubleArray(n60) { interp(tt[it], ts, ys) }
        }
        val idx = DoubleArray(xs.size) { it.toDouble() }
        val out = FloatArray(2 * T_IN)
        for (i in 0 until T_IN) {
            val p = (xs.size - 1).toDouble() * i / (T_IN - 1)
            out[i] = interp(p, idx, xs).toFloat()
            out[T_IN + i] = interp(p, idx, ys).toFloat()
        }
        return out
    }

    /** Like numpy's round: halves go to the even neighbor. */
    private fun Double.roundHalfEven(): Double = Math.rint(this)

    /** Linear interpolation of [fp] at [x] over increasing [xp], held flat beyond either end (numpy.interp). */
    private fun interp(x: Double, xp: DoubleArray, fp: DoubleArray): Double {
        if (x <= xp[0]) return fp[0]
        if (x >= xp.last()) return fp.last()
        var lo = 0
        var hi = xp.size - 1
        while (hi - lo > 1) { val mid = (lo + hi) ushr 1; if (xp[mid] <= x) lo = mid else hi = mid }
        val span = xp[hi] - xp[lo]
        return if (span <= 0.0) fp[hi] else fp[lo] + (fp[hi] - fp[lo]) * (x - xp[lo]) / span
    }

    /** How words are ranked; the models' tuned values are in assets/swipe/scoring.json. */
    data class Params(
        /** Length normalization of the word's probability (γ). */
        val gamma: Double,
        /** Weight of the word's frequency, 0 to 255 (λ). */
        val lambda: Double,
        /** Bonus per letter (β). */
        val beta: Double,
        /** Pruning: how deep beginnings are favored while searching (γp, βp). */
        val gammaPrune: Double,
        val betaPrune: Double,
        val beam: Int = 100,
    )

    /**
     * The dictionary as a tree of letters (a to z): one node per word beginning, the word itself on
     * its last node. Apostrophes aren't letters the models know, so "well" and "we'll" share a node;
     * each node keeps its commonest plain spelling and its commonest one with an apostrophe, and
     * [spelling] picks between them by whether the swipe went through the apostrophe key.
     * Frequencies are 0 to 255, in proportion to the log of how common the word is.
     */
    class Lexicon(entries: Sequence<Pair<String, Int>>) {
        private var size = 1
        private var ch = ByteArray(1 shl 16).also { it[0] = -1 }
        private var firstChild = IntArray(1 shl 16) { -1 }
        private var nextSibling = IntArray(1 shl 16) { -1 }
        private var depth = IntArray(1 shl 16)
        private var word = arrayOfNulls<String>(1 shl 16)
        private var freq = IntArray(1 shl 16)
        private var plain = arrayOfNulls<String>(1 shl 16)
        private var plainFreq = IntArray(1 shl 16)
        private var apos = arrayOfNulls<String>(1 shl 16)
        private var aposFreq = IntArray(1 shl 16)

        init { for ((w, f) in entries) add(w, f) }

        val nodes get() = size

        private fun grow() {
            val n = ch.size * 2
            ch = ch.copyOf(n); firstChild = firstChild.copyOf(n).also { it.fill(-1, size, n) }
            nextSibling = nextSibling.copyOf(n).also { it.fill(-1, size, n) }
            depth = depth.copyOf(n); word = word.copyOf(n); freq = freq.copyOf(n)
            plain = plain.copyOf(n); plainFreq = plainFreq.copyOf(n); apos = apos.copyOf(n); aposFreq = aposFreq.copyOf(n)
        }

        private fun child(n: Int, c: Int): Int {
            var k = firstChild[n]
            while (k >= 0) { if (ch[k].toInt() == c) return k; k = nextSibling[k] }
            return -1
        }

        fun add(display: String, f: Int) {
            // a to z (and apostrophes) only: anything else can't be swiped
            if (display.any { it != '\'' && it != '’' && it.lowercaseChar() !in 'a'..'z' }) return
            var n = 0
            for (raw in display) {
                if (raw == '\'' || raw == '’') continue
                val c = raw.lowercaseChar() - 'a'
                var k = child(n, c)
                if (k < 0) {
                    if (size == ch.size) grow()
                    k = size++
                    ch[k] = c.toByte(); depth[k] = depth[n] + 1
                    nextSibling[k] = firstChild[n]; firstChild[n] = k
                }
                n = k
            }
            if (n == 0) return
            if (word[n] == null || f > freq[n]) { word[n] = display; freq[n] = f }
            if (display.any { it == '\'' || it == '’' }) { if (apos[n] == null || f > aposFreq[n]) { apos[n] = display; aposFreq[n] = f } }
            else if (plain[n] == null || f > plainFreq[n]) { plain[n] = display; plainFreq[n] = f }
        }

        /**
         * The word to show for node [n]. Swiped through the apostrophe key ([apostrophe]), its spelling
         * with one ("we'll"); otherwise its plain one ("well"), unless that's far rarer than the one
         * with an apostrophe (by more than [PLAIN_MARGIN]): "dont" and "im" are in the word list, but
         * "don't" and "I'm" are meant. A node with only one spelling has that one either way.
         */
        internal fun spelling(n: Int, apostrophe: Boolean): String? {
            val p = plain[n]; val a = apos[n]
            if (p == null || a == null) return p ?: a
            return if (apostrophe || aposFreq[n] - plainFreq[n] > PLAIN_MARGIN) a else p
        }

        /**
         * How common the spelling [spelling] picks is: its own frequency, not the node's best. "is"
         * (224) and the list's stray "i's" (35) share a node; swiped through the apostrophe, "i's" must
         * be weighed as the rare thing it is, not borrow "is"'s place above "I'd" (142).
         */
        internal fun spellingFreq(n: Int, apostrophe: Boolean): Int {
            val w = spelling(n, apostrophe) ?: return freq[n]
            return when (w) { apos[n] -> aposFreq[n]; plain[n] -> plainFreq[n]; else -> freq[n] }
        }

        /** Node [n]'s other spelling (the one [spelling] didn't pick), if it has two. */
        internal fun otherSpelling(n: Int, apostrophe: Boolean): String? {
            val p = plain[n] ?: return null
            val a = apos[n] ?: return null
            return if (spelling(n, apostrophe) == a) p else a
        }

        /** [display]'s node, or -1 when it isn't spelled out here (or has other than a to z). */
        private fun node(display: String): Int {
            var n = 0
            for (raw in display) {
                if (raw == '\'' || raw == '’') continue
                val c = raw.lowercaseChar() - 'a'
                if (c !in 0..25) return -1
                n = child(n, c)
                if (n < 0) return -1
            }
            return if (n == 0) -1 else n
        }

        /** How common the word spelled by [display]'s letters is (whatever its case or spelling), or null if there's none. */
        fun freqOf(display: String): Int? = node(display).takeIf { it > 0 && word[it] != null }?.let { freq[it] }

        /**
         * [display] (a to z only) at [f], up or down from what it was: a word learned from swiping.
         * Never touches another word with the same letters ("Will" when "will" is here).
         */
        fun put(display: String, f: Int) {
            val n = node(display)
            if (n < 0 || word[n] == null) { add(display, f); return }
            if (word[n] != display || apos[n] != null) return
            word[n] = display; freq[n] = f; plain[n] = display; plainFreq[n] = f
        }

        /** Takes [display] out, when it's its letters' only word (one [put] in). */
        fun remove(display: String) {
            val n = node(display)
            if (n < 0 || word[n] != display || apos[n] != null) return
            word[n] = null; freq[n] = 0; plain[n] = null; plainFreq[n] = 0
        }

        internal fun letter(n: Int) = ch[n].toInt()
        internal fun depth(n: Int) = depth[n]
        internal fun word(n: Int) = word[n]
        internal fun freq(n: Int) = freq[n]
        internal inline fun forChildren(n: Int, f: (Int) -> Unit) { var k = firstChild[n]; while (k >= 0) { f(k); k = nextSibling[k] } }

        companion object {
            /**
             * How much commoner (in the 0 to 255 frequencies) a word's apostrophe spelling must be for
             * an unswiped apostrophe to still get it: "don't" over "dont" (70), "can't" over "cant" (69),
             * "let's" over "lets" (31), but "its" over "it's" (9), "well" over "we'll", "were" over "we're".
             */
            val PLAIN_MARGIN get() = T.swipePlainMargin.v
            /** From "word<TAB>frequency" lines (assets/words_en.txt). */
            fun parse(lines: Sequence<String>) = Lexicon(lines.mapNotNull { l ->
                val tab = l.indexOf('\t')
                if (tab <= 0) null else l.substring(0, tab) to (l.substring(tab + 1).trim().toIntOrNull() ?: 1)
            })
        }
    }

    /** A word the swipe may be, its score, and the node's other spelling (with or without an apostrophe), if any. */
    class Candidate(val word: String, val score: Double, val other: String? = null)

    private fun String.hasApostrophe() = any { it == '\'' || it == '’' }

    /**
     * [found] as they're offered: swiped through the apostrophe key ([apostrophe]), the words with
     * an apostrophe first (in their order), since that's what was asked for; and each word's other
     * spelling straight after it, so "well" offers "we'll" next, and "we'll" offers "well".
     */
    fun spellings(found: List<Candidate>, apostrophe: Boolean): List<Candidate> {
        val ordered = if (apostrophe) found.sortedByDescending { it.word.hasApostrophe() } else found
        return ordered.flatMap { c -> listOfNotNull(c, c.other?.let { Candidate(it, c.score) }) }.distinctBy { it.word }
    }

    /**
     * A swipe through the apostrophe key, without the trip there and back. Each run of points in the
     * key ([inKey], one flag per point) is cut out, with the straight stretches into and out of it
     * (points within [tolerance] of the line from the corner where the path turned toward the key);
     * the corners either side are joined directly, and the time the detour took shrinks to what the
     * straight line would have. What's left reads like the word swiped without its apostrophe:
     * "don't" as d-o-n-t, not d-o-n, down past b, v, c and x, then up to t.
     */
    fun cutDetours(points: List<Point>, inKey: List<Boolean>, tolerance: Float): List<Point> {
        require(points.size == inKey.size)
        val n = points.size
        val keep = BooleanArray(n) { !inKey[it] }
        // whether every point from i to j lies within tolerance of the line from point i to point j
        fun straight(i: Int, j: Int): Boolean {
            val a = points[i]; val b = points[j]
            val dx = (b.x - a.x).toDouble(); val dy = (b.y - a.y).toDouble()
            val len = kotlin.math.hypot(dx, dy)
            for (k in minOf(i, j)..maxOf(i, j)) {
                val p = points[k]
                val d = if (len < 1e-6) kotlin.math.hypot((p.x - a.x).toDouble(), (p.y - a.y).toDouble())
                    else kotlin.math.abs(dx * (p.y - a.y) - dy * (p.x - a.x)) / len
                if (d > tolerance) return false
            }
            return true
        }
        var i = 0
        while (i < n) {
            if (!inKey[i]) { i++; continue }
            var b = i
            while (b + 1 < n && inKey[b + 1]) b++
            // the corner before: back along the straight way in
            if (i > 0) {
                var s = i - 1
                while (s - 1 >= 0 && straight(s - 1, i)) s--
                for (k in s + 1 until i) keep[k] = false
            }
            // and the corner after: on along the straight way out
            if (b < n - 1) {
                var e = b + 1
                while (e + 1 < n && straight(b, e + 1)) e++
                for (k in b + 1 until e) keep[k] = false
            }
            i = b + 1
        }
        val out = ArrayList<Point>(n)
        var shift = 0L
        var last = -1
        for (k in 0 until n) {
            if (!keep[k]) continue
            if (last >= 0 && k > last + 1) {
                // a gap: as long as the straight line from the last point kept to this one would take
                var path = 0.0
                for (m in last until k) path += kotlin.math.hypot((points[m + 1].x - points[m].x).toDouble(), (points[m + 1].y - points[m].y).toDouble())
                val direct = kotlin.math.hypot((points[k].x - points[last].x).toDouble(), (points[k].y - points[last].y).toDouble())
                val took = points[k].t - points[last].t
                if (path > 1e-6) shift += took - (took * (direct / path)).toLong()
            }
            out += Point(points[k].x, points[k].y, points[k].t - shift)
            last = k
        }
        return out.ifEmpty { points }
    }

    /** A loop drawn in the swipe (Swype's sign for a doubled letter): the letters under it, one or two when it sits between keys. */
    class Loop(val letters: Set<Char>)

    /**
     * The loops drawn in [points], over the keyboard whose a-to-z key centers are [keys] (both in the
     * [0, 1] frame). Measured in keys (a key's width across, a row's height down): the path, taken a
     * step of [LOOP_STEP] at a time, turns at least [LOOP_TURN] one way within [LOOP_MAX_LENGTH] of
     * travel, and stays in a patch at most [LOOP_MAX_SIZE] across but not under [LOOP_MIN_SIZE] (finger
     * jitter). A corner or a hairpin turns half that, and a squiggle's turns cancel out.
     */
    fun loops(points: List<Point>, keys: FloatArray): List<Loop> {
        if (points.size < 3 || keys.size < 2 * LETTERS) return emptyList()
        fun kx(c: Char) = keys[2 * (c - 'a')]
        fun ky(c: Char) = keys[2 * (c - 'a') + 1]
        val kw = kotlin.math.abs(kx('w') - kx('q')); val kh = kotlin.math.abs(ky('a') - ky('q'))
        if (kw < 1e-6f || kh < 1e-6f) return emptyList()
        // the path in keys, a point every LOOP_STEP along it
        val xs = ArrayList<Double>(); val ys = ArrayList<Double>()
        var px = points[0].x / kw.toDouble(); var py = points[0].y / kh.toDouble()
        xs += px; ys += py
        var carry = 0.0
        for (k in 1 until points.size) {
            val qx = points[k].x / kw.toDouble(); val qy = points[k].y / kh.toDouble()
            var seg = kotlin.math.hypot(qx - px, qy - py)
            while (carry + seg >= LOOP_STEP) {
                val f = (LOOP_STEP - carry) / seg
                px += (qx - px) * f; py += (qy - py) * f
                xs += px; ys += py
                seg = kotlin.math.hypot(qx - px, qy - py); carry = 0.0
            }
            carry += seg; px = qx; py = qy
        }
        if (xs.size < 4) return emptyList()
        val heading = DoubleArray(xs.size - 1) { kotlin.math.atan2(ys[it + 1] - ys[it], xs[it + 1] - xs[it]) }
        val turn = DoubleArray(heading.size - 1) {
            var d = heading[it + 1] - heading[it]
            while (d > Math.PI) d -= 2 * Math.PI
            while (d < -Math.PI) d += 2 * Math.PI
            d
        }
        val found = ArrayList<Loop>()
        var i = 0
        while (i < turn.size) {
            var sum = 0.0
            var hit = -1
            for (j in i until turn.size) {
                // a loop is a smooth curve: a sharp corner (a key the word turns at) ends the stretch,
                // so a word whose corners happen to go round one way ("healthy": t, h, y) isn't one
                var corner = 0.0
                for (k in maxOf(i, j - LOOP_CORNER_STEPS + 1)..j) corner += turn[k]
                if (kotlin.math.abs(corner) > LOOP_MAX_CORNER) break
                sum += turn[j]
                if ((j - i + 1) * LOOP_STEP > LOOP_MAX_LENGTH) break
                if (kotlin.math.abs(sum) >= LOOP_TURN) { hit = j; break }
            }
            if (hit < 0) { i++; continue }
            val from = i; val to = hit + 2
            var minX = Double.MAX_VALUE; var maxX = -Double.MAX_VALUE; var minY = Double.MAX_VALUE; var maxY = -Double.MAX_VALUE
            var cx = 0.0; var cy = 0.0
            for (k in from..to) { minX = minOf(minX, xs[k]); maxX = maxOf(maxX, xs[k]); minY = minOf(minY, ys[k]); maxY = maxOf(maxY, ys[k]); cx += xs[k]; cy += ys[k] }
            val size = maxOf(maxX - minX, maxY - minY)
            if (size > LOOP_MAX_SIZE || size < LOOP_MIN_SIZE) { i++; continue }
            // and it comes back round: the path passes close to where it was a key or more of travel before
            // (a word whose corners go round one way, "address": d, r, e, s, ends a key from where it started)
            val end = minOf(xs.size - 1, to + LOOP_CLOSE_STEPS)
            var closed = false
            for (a in from..end) for (b in a + LOOP_CLOSE_STEPS..end) if (kotlin.math.hypot(xs[b] - xs[a], ys[b] - ys[a]) <= LOOP_CLOSE) { closed = true; break }
            if (!closed) { i++; continue }
            cx /= (to - from + 1); cy /= (to - from + 1)
            val near = ('a'..'z').map { c -> c to kotlin.math.hypot(kx(c) / kw - cx, ky(c) / kh - cy) }.sortedBy { it.second }
            val letters = near.filter { it.second <= near[0].second + LOOP_BETWEEN_KEYS }.take(2).map { it.first }.toSet()
            if (near[0].second <= LOOP_MAX_OFF_KEY) found += Loop(letters)
            i = hit + 1
        }
        return found
    }

    /** The letters [word] doubles ("good" {o}, "committee" {m, t, e}). */
    internal fun doubledLetters(word: String): Set<Char> {
        val out = HashSet<Char>()
        var last = ' '
        for (ch in word) {
            val c = ch.lowercaseChar()
            if (c !in 'a'..'z') continue
            if (c == last) out += c
            last = c
        }
        return out
    }

    /**
     * [found] reranked for the [loops] drawn: a word that doubles a letter a loop sat on gains
     * [LOOP_BONUS] for it, enough to beat context and frequency (a loop is a deliberate sign).
     */
    fun withLoops(found: List<Candidate>, loops: List<Loop>): List<Candidate> {
        if (loops.isEmpty()) return found
        return found.map { c ->
            val doubles = doubledLetters(c.word)
            val matched = loops.count { l -> l.letters.any { it in doubles } }
            if (matched == 0) c else Candidate(c.word, c.score + LOOP_BONUS * matched, c.other)
        }.sortedByDescending { it.score }
    }

    /** Loops, in keys: the step the path is taken in, the turn, the most travel and the patch's size. */
    private const val LOOP_STEP = 0.12
    private const val LOOP_TURN = 260.0 * Math.PI / 180.0
    /** The most a loop turns over [LOOP_CORNER_STEPS] steps: a circle a third of a key across stays under it, a word's sharp corner doesn't. */
    private const val LOOP_CORNER_STEPS = 3
    private const val LOOP_MAX_CORNER = 115.0 * Math.PI / 180.0
    private const val LOOP_MAX_LENGTH = 5.0
    /** How near the path must come back to itself, and after how many steps (about a key) of travel. */
    private const val LOOP_CLOSE = 0.45
    private const val LOOP_CLOSE_STEPS = 8
    private const val LOOP_MAX_SIZE = 1.6
    private const val LOOP_MIN_SIZE = 0.25
    /** How far the loop's middle may be from its key, and the second key it may also mean when it sits between two. */
    private const val LOOP_MAX_OFF_KEY = 0.65
    private const val LOOP_BETWEEN_KEYS = 0.3
    val LOOP_BONUS get() = T.swipeLoopBonus.v.toDouble()

    private const val NEG = -1e30

    /** How many of [word]'s letters repeat the letter before ("good" 1, "committee" 3), case and apostrophes aside. */
    internal fun doubled(word: String): Int {
        var n = 0
        var last = ' '
        for (ch in word) {
            val c = ch.lowercaseChar()
            if (c !in 'a'..'z') continue
            if (c == last) n++
            last = c
        }
        return n
    }

    private fun lse(a: Double, b: Double): Double {
        val hi = max(a, b)
        val lo = if (hi == a) b else a
        return if (lo <= NEG) hi else hi + ln1p(exp(lo - hi))
    }

    /**
     * The words [logp] most likely spells, best first. [logp] is [T_OUT] rows of 27 log-probabilities
     * (a to z, then blank). Each step every kept beginning may stay (a blank, or its last letter
     * again) or grow by one letter its tree allows; the best [Params.beam] survive, deeper ones
     * favored so long words aren't crowded out. At the end, the beginnings that are whole words are
     * ranked by Eq. 3: their probability over length^γ, plus λ × frequency, plus β × length. Each is
     * shown in the spelling [apostrophe] calls for ([Lexicon.spelling]), its other one kept beside it.
     */
    fun search(logp: Array<FloatArray>, lex: Lexicon, p: Params, n: Int = 5, apostrophe: Boolean = false): List<Candidate> {
        var beams = HashMap<Int, DoubleArray>().apply { put(0, doubleArrayOf(0.0, NEG)) } // node -> [ends in blank, ends in a letter]
        for (row in logp) {
            val next = HashMap<Int, DoubleArray>(beams.size * 4)
            fun add(node: Int, pb: Double, pnb: Double) {
                val cur = next.getOrPut(node) { doubleArrayOf(NEG, NEG) }
                cur[0] = lse(cur[0], pb); cur[1] = lse(cur[1], pnb)
            }
            val blank = row[BLANK].toDouble()
            for ((node, s) in beams) {
                val tot = lse(s[0], s[1])
                add(node, tot + blank, NEG)
                val last = if (node == 0) -1 else lex.letter(node)
                if (node != 0) add(node, NEG, s[1] + row[last])
                lex.forChildren(node) { k ->
                    val c = lex.letter(k)
                    // the same letter twice needs a blank between, or it collapses into one
                    add(k, NEG, (if (c == last) s[0] else tot) + row[c])
                }
            }
            beams = if (next.size <= p.beam) next else HashMap<Int, DoubleArray>(p.beam * 2).also { keep ->
                next.entries.sortedByDescending { (node, s) ->
                    val d = lex.depth(node)
                    lse(s[0], s[1]) / max(d, 1).toDouble().pow(p.gammaPrune) + p.betaPrune * d
                }.take(p.beam).forEach { keep[it.key] = it.value }
            }
        }
        class Found(val word: String, val shape: Double, val rest: Double, val len: Int, val other: String?)
        val found = beams.mapNotNull { (node, s) ->
            val w = lex.spelling(node, apostrophe) ?: return@mapNotNull null
            val len = lex.depth(node)
            Found(w, lse(s[0], s[1]) / len.toDouble().pow(p.gamma), p.lambda * lex.spellingFreq(node, apostrophe), len, lex.otherSpelling(node, apostrophe))
        }
        // where the swipe can't tell a doubled letter from a single one (its word with the letter
        // once, "god" for "good", is found and fits the shape as well), the doubled one gets no
        // length bonus for the letter never drawn: the context and use decide. Where the shape does
        // tell them apart ("off", "of"), the bonus stays (voicebar-ehp.9)
        val singles = HashMap<String, Double>().apply { for (f in found) if (doubled(f.word) == 0) merge(single(f.word), f.shape, ::maxOf) }
        return found.map { f ->
            val extra = doubled(f.word)
            val unseen = if (extra > 0 && singles[single(f.word)]?.let { kotlin.math.abs(it - f.shape) <= SAME_SHAPE } == true) extra else 0
            Candidate(f.word, f.shape + f.rest + p.beta * (f.len - unseen), f.other)
        }.sortedByDescending { it.score }.take(n)
    }

    /** How close two words' fits to the swipe are for the swipe to be no help between them. */
    private const val SAME_SHAPE = 1.0

    /** [word] in lowercase letters with each run of one letter drawn once ("good" "god"), as a swipe draws it. */
    internal fun single(word: String): String = buildString {
        for (ch in word) {
            val c = ch.lowercaseChar()
            if (c in 'a'..'z' && (isEmpty() || last() != c)) append(c)
        }
    }
}
