package com.ryderdavid.voicebar.voice

import com.ryderdavid.voicebar.tuning.T

import org.json.JSONObject
import java.util.Locale

/**
 * Spelling validity, usage ranking and explicit user intent are independent.
 *
 * A word is a word ([known], never corrected) when it's in the spelling list, or in common enough
 * use in the usage list ([words], with [freqs]): the spelling list is ordinary lowercase words only,
 * so names, places, months, languages and abbreviations ("english", "june", "fyi") are words by use.
 * [casing] is how such words are written ("English", "FYI"), put right when typed in lowercase.
 */
class WordSuggester(
    words: List<String>,
    private val extra: () -> Collection<String> = { emptyList() },
    freqs: IntArray? = null,
    spelling: Collection<String> = words,
    fastLocal: Boolean = true,
    casing: Collection<String> = emptyList(),
) {
    private val legacy = if (fastLocal) null else LegacyWordSuggester(words, extra, freqs)
    private fun normalize(s: String) = s.lowercase(Locale.ROOT).replace('’', '\'')
    private val valid = spelling.mapTo(HashSet(), ::normalize).apply {
        // The spelling export omits capital-I contractions, although the frequency lexicon
        // contains them. They are grammatical words, not learned misspellings.
        addAll(listOf("i'm", "i'll", "i've", "i'd"))
    }
    private val frequency = HashMap<String, Int>().apply {
        words.forEachIndexed { i, w -> put(normalize(w), freqs?.getOrNull(i) ?: FREQ_TYPED) }
    }
    private val cased = casing.filter { it.isNotBlank() && !it.startsWith("#") }.map { it.removePrefix("!") }.associateBy(::normalize)
    /** Written forms that apply though the lowercase is an ordinary word too ("john" as "John"): "!" in the casing list. */
    private val forced = casing.filter { it.startsWith("!") && it.length > 1 }.map { it.drop(1) }.associateBy(::normalize)
    private val canonical = words.associateBy(::normalize) + cased.filterKeys { it !in valid }
    /** Words by use: in the usage list at least [KNOWN_FREQ] (two letters, [SHORT_KNOWN_FREQ]), not a known misspelling. */
    private val inUse = if (freqs == null) emptySet() else frequency.filter { (w, f) -> usedEnough(w, f, KNOWN_FREQ) }.keys
    /** Every word that counts as one: listed spellings and words by use. */
    private val real: Set<String> = HashSet(valid).apply {
        addAll(inUse)
        // a name Wiktionary has that's in the usage list is a name, however rare ("Abercromby")
        if (freqs != null) addAll(cased.keys.filter { it in frequency && it.length >= 3 })
    }
    /** What a slip may be corrected to: listed spellings, words by use of three letters up, and less common listed words ([MIN_FREQ], four letters up). */
    private val targets: Set<String> = HashSet(valid).apply {
        // two-letter words by use ("de", "st", "tv") are left alone when typed, never offered as a fix;
        // a list given without frequencies says nothing about use (its words are only ranked by it)
        addAll(inUse.filter { it.length >= 3 })
        if (freqs != null) addAll(frequency.filter { (w, f) -> w.length >= 4 && usedEnough(w, f, MIN_FREQ) }.keys)
    }
    private val index = PrefixIndex(targets.associateWith { weight(frequency[it] ?: 1) })
    /**
     * Each word with an apostrophe by its spelling without ("wheres" for "where's", "todays" for
     * "today's"): the commonest one, when it's common enough ([MIN_APOSTROPHE_FREQ]).
     */
    private val apostrophes: Map<String, String> = HashMap<String, String>().apply {
        for ((w, f) in frequency) {
            if ('\'' !in w || f < MIN_APOSTROPHE_FREQ || w.startsWith('\'') || w.endsWith('\'')) continue
            val plain = w.replace("'", "")
            if (plain.length < 2 || !plain.all { it in 'a'..'z' }) continue
            val had = get(plain)
            if (had == null || (frequency[had] ?: 0) < f) put(plain, w)
        }
    }
    private val typed = HashMap<String, Int>()
    private val kept = HashSet<String>()
    /** Put back once with ⌫ after a fix: left as typed until the keyboard restarts, kept for good only when put back twice ([undone]). */
    private val held = HashSet<String>()
    /** How often each word has been put back after a fix. */
    private val undoneTimes = HashMap<String, Int>()
    /** Words whose capitals were put back twice: written in lowercase on purpose ("adb"). */
    private val lower = HashSet<String>()
    private var personal = emptySet<String>()
    private var personalCase = emptyMap<String, String>()
    private var overlay = PrefixIndex(emptyMap())
    @Volatile var revision = 0L
        private set
    internal var lastReason: TypingDiagnostics.Event? = null
        private set

    init { refreshPersonal() }

    /** Call at session/dictionary revision changes, not while looking up each prefix. */
    @Synchronized fun refreshPersonal() {
        val raw = extra().toList()
        val fresh = raw.mapTo(HashSet(), ::normalize)
        personalCase = raw.associateBy(::normalize)
        if (fresh == personal) return
        personal = fresh
        rebuildOverlay()
    }
    private fun rebuildOverlay() {
        val entries = HashMap<String, Double>()
        for ((raw, n) in typed) {
            val w = normalize(raw)
            if (w in real || w in personal || w in kept)
                entries[w] = (entries[w] ?: 0.0) + weight(FREQ_TYPED) * n.coerceIn(1, 100)
        }
        for (w in personal + kept) entries.putIfAbsent(w, weight(FREQ_TYPED))
        overlay = PrefixIndex(entries)
        revision++
    }
    @Synchronized fun suggest(prefix: String, n: Int = 3): List<String> {
        if (prefix.isEmpty() || prefix.length > MAX_TOKEN) return emptyList()
        val p = normalize(prefix)
        return (overlay.top(p, n) + index.top(p, n)).distinct().take(n)
            .map { caseLike(prefix, personalCase[it] ?: canonical[it] ?: it) }
    }
    @Synchronized fun nextLetters(prefix: String): FloatArray? {
        if (prefix.length > MAX_TOKEN) return null
        val p = normalize(prefix)
        val masses = index.nextMass(p)
        val own = overlay.nextMass(p)
        for (i in masses.indices) masses[i] += own[i]
        val sum = masses.sum()
        return if (sum <= 0) null else FloatArray(26) { (masses[it] / sum).toFloat() }
    }

    /**
     * How likely the word being typed ends at [prefix] rather than going on: its own weight over the
     * weight of every word it starts (the user's own words weighed in, as in [nextLetters]). Near 0
     * mid-word ("ignor"), high after a finished common word ("the"); null when nothing starts so.
     */
    @Synchronized fun endOdds(prefix: String): Float? {
        if (prefix.isEmpty() || prefix.length > MAX_TOKEN) return null
        val p = normalize(prefix)
        val total = index.prefixMass(p) + overlay.prefixMass(p)
        if (total <= 0) return null
        return ((index.exact(p) + overlay.exact(p)) / total).toFloat()
    }

    /** A part of a split or join: one of the user's words, or a listed word at least [bar] common ("a" and "i" always). */
    private fun usable(part: String, bar: Int): Boolean = part == "a" || part == "i" ||
        part.length >= 2 && (part in personal || part in kept || (part in real && (frequency[part] ?: 0) >= bar))
    private fun freqOf(part: String): Int = if (part in personal || part in kept) FREQ_TYPED else frequency[part] ?: FREQ_TYPED

    /**
     * A run-together word put right: "thebtyped" as "the typed" (a letter just above space typed for
     * it), or "thetyped" (a space missed; both parts common). Only for a word that isn't one; null
     * when no split clearly wins.
     */
    @Synchronized fun splitSlip(word: String): String? {
        if (word.length < 3 || word.length > MAX_TOKEN || !word.all { it.isLetter() }) return null
        val w = normalize(word)
        if (w in real || w in personal || w in kept) return null
        // every way to cut the run into listed words, each cut a letter above space typed for it or a missed
        // space ("inknownis" as "i know is": two slips of the first kind); the likeliest wins, clearly
        val found = ArrayList<Pair<String, Float>>()
        val lowerStart = word[0].isLowerCase()
        var budget = SPLIT_SEARCH_BUDGET
        fun go(start: Int, bar: Int, parts: List<String>, score: Float, missed: Int = 0) {
            // three pieces or more only where every cut was a letter typed for space: a run cut at guessed
            // missed spaces as well reads as words all too often ("rathernthan" as "rat her th an")
            if (parts.size >= 2 && missed > 0) return
            if (budget-- <= 0 || parts.size >= MAX_SPLIT_PARTS) return
            // the next part ends before a letter above space (dropped), or where a space was missed
            for (end in start + 1..w.length) {
                val part = w.substring(start, end)
                // a two-letter piece only when it's one of the commonest words ("to", "my"; not "lo", "er")
                if (part.length == 2 && part !in personal && part !in kept && (frequency[part] ?: 0) < SHORT_PART_FREQ) continue
                // and every piece a spelled word or one of yours: names and scraps of the list ("ana") don't count
                if (part.length >= 2 && part !in personal && part !in kept && part !in valid) continue
                if (end == w.length) {
                    if (parts.isNotEmpty() && usable(part, bar)) found += (parts + part).joinToString(" ") to score + lnWeight(freqOf(part))
                    continue
                }
                if (!usable(part, if (parts.isEmpty()) KNOWN_FREQ else bar)) continue
                // before the part ends, the bar for its own words: the stricter of its two cuts'
                if (end <= w.length - 2 && w[end] in SPACE_NEIGHBORS)
                    go(end + 1, KNOWN_FREQ, parts + part, score + lnWeight(freqOf(part)) - spaceSlipCost(w[end]), missed)
                if (lowerStart && usable(part, SPLIT_FREQ) && (parts.isEmpty() || usable(part, bar)))
                    go(end, SPLIT_FREQ, parts + part, score + lnWeight(freqOf(part)) - MISSED_SPACE_COST, missed + 1)
            }
        }
        go(0, KNOWN_FREQ, emptyList(), 0f)
        // three or more pieces only from pieces that are words of their own (two letters up, bar "a" and "i")
        // and at most one of them a two-letter word ("sly um er" isn't "slynumber")
        found.removeAll { (k, _) -> k.split(' ').let { it.size > 2 && (it.count { p -> p.length < 2 } > 1 || it.count { p -> p.length <= 2 && p != "a" && p != "i" } > 1) } }
        val ranked = found.groupBy { it.first }.map { (k, v) -> k to v.maxOf { it.second } }.sortedByDescending { it.second }
        val best = ranked.firstOrNull() ?: return null
        if (ranked.size > 1 && best.second - ranked[1].second < MARGIN) return null
        return caseLike(word, best.first.split(' ').joinToString(" ") { canonical[it] ?: it })
    }

    /**
     * A number-row key tapped for the letter key just under it ("lo9k" for "look", "we3k" for "week"): the
     * digits turned back to those letters, then the word as it reads, or the run-together words it splits
     * into. Only for a word with letters on both sides of its digits and no listing of its own ("mp3", "h2o"
     * stay), and only a clear winner; null otherwise. The caller decides whether the typing was fast enough
     * for a digit to be a slip.
     */
    @Synchronized fun digitSlip(token: String, grid: KeyGrid? = null): String? {
        if (token.length !in 4..MAX_TOKEN || !token.first().isLetter() || !token.last().isLetter()) return null
        if (token.none { it in DIGIT_LETTERS } || token.count { it.isLetter() } < 3) return null
        if (token.any { !it.isLetter() && it !in DIGIT_LETTERS && it != '\'' }) return null
        val sub = token.map { DIGIT_LETTERS[it] ?: it }.joinToString("").lowercase()
        val fixed = when {
            known(sub) -> sub
            else -> splitSlip(sub) ?: if (grid != null && sub.length >= 5) correct(sub, List(sub.length) { null }, grid) else null
        } ?: return null
        return caseLike(token, canonical[fixed] ?: fixed)
    }

    /**
     * A word broken by a stray space put back together: [first] and [second] ("ig" "noring") as
     * "ignoring", or with a letter just above space where the space went ("ig" "oring"). Never two
     * words that are both words; null unless the joined word is listed. With the keys' [grid], a
     * piece after the space that isn't a word may carry one slip more ("ai" "h" as "with": the
     * space stood for the t, the a for the w beside it).
     */
    @Synchronized fun joinSlip(first: String, second: String, grid: KeyGrid? = null): String? = joinSlipCost(first, second, grid)?.first

    /** [joinSlip], with what its slips cost (0 for a plain join). */
    @Synchronized internal fun joinSlipCost(first: String, second: String, grid: KeyGrid? = null): Pair<String, Float>? {
        if (first.isEmpty() || second.isEmpty() || first.length + second.length + 1 > MAX_TOKEN ||
            !first.all { it.isLetter() } || !second.all { it.isLetter() }) return null
        val f = normalize(first); val s = normalize(second)
        if (known(f) && known(s)) return null
        (listOf(f + s) + SPACE_NEIGHBORS.map { "$f$it$s" }).filter { usable(it, KNOWN_FREQ) }.maxByOrNull { freqOf(it) }
            ?.let { return caseLike(first, canonical[it] ?: it) to 0f }
        // one slip more: only when the piece just typed is no word (a broken word's tail) and the one
        // before no ordinary word either (a fragment, or an abbreviation typed in lowercase: "ai"; not
        // "the", where "ine" is on its way to "inevitable"), never past what a long correction may
        // cost, and only a clear winner
        // (a letter on its own is no word here, but for "a" and "I": "h" is common in the list, as initials and units)
        fun word(p: String) = known(p) && (p.length > 1 || p == "a" || p == "i")
        if (grid == null || word(s) || (word(f) && properCase(f) == null) || f.length + s.length < 3) return null
        val costs = HashMap<String, Float>()
        fun around(base: String, baseCost: Float) = visitSingleEdits(base, grid) { candidate, edit, _ ->
            val cost = baseCost + when (edit) {
                LetterEdit.NEIGHBOR -> NEIGHBOR_SLIP_COST
                LetterEdit.SWAP -> SWAP_COST
                LetterEdit.EXTRA -> EXTRA_COST
                LetterEdit.MISSING -> MISSED_COST
            }
            if (cost <= MAX_SLIP_COST && candidate != f && candidate != s && cost < (costs[candidate] ?: Float.MAX_VALUE) &&
                usable(candidate, KNOWN_FREQ)) costs[candidate] = cost
            true
        }
        around(f + s, 0f)
        for (c in 'a'..'z') around("$f$c$s", if (c in SPACE_NEIGHBORS) 0f else SPACE_FOR_LETTER_COST)
        val ranked = costs.entries.map { (w, cost) -> Triple(w, cost, FREQ_WEIGHT * lnWeight(freqOf(w)) - cost) }
            .sortedByDescending { it.third }
        val best = ranked.firstOrNull() ?: return null
        if (ranked.size > 1 && best.third - ranked[1].third < MARGIN) return null
        return caseLike(first, canonical[best.first] ?: best.first) to best.second
    }

    private data class Candidate(val word: String, val cost: Float, val freq: Int) {
        val score get() = FREQ_WEIGHT * lnWeight(freq) - cost
    }

    internal enum class LetterEdit { NEIGHBOR, EXTRA, SWAP, MISSING }
    internal data class RepairLexeme(val word: String, val frequency: Int)

    private fun editFrequency(word: String) = when {
        word in personal || word in kept -> maxOf(frequency[word] ?: 0, FREQ_TYPED)
        word in targets -> frequency[word] ?: 0
        else -> 0
    }

    @Synchronized internal fun repairLexeme(word: String, minimum: Int = MIN_FREQ): RepairLexeme? {
        val freq = editFrequency(word)
        if (freq < minimum) {
            // a slip's fix that is a contraction or possessive without its apostrophe ("dpnt" to "dont"): spelled out
            val spelled = spelledOut(word) ?: return null
            val f = frequency[spelled] ?: return null
            return if (f < minimum) null else RepairLexeme(written(spelled), f)
        }
        return RepairLexeme(personalCase[word] ?: canonical[word] ?: word, freq)
    }

    /**
     * [w] (lowercase, no apostrophe) with its apostrophe: "wheres" as "where's", "hed" as "he'd". A
     * word in use in its own right ("its", "williams", "hawaii") only when the apostrophe form is far
     * commoner ([CONTRACTION_GAP]: "wont", "cant"). Null when it has none.
     */
    private fun spelledOut(w: String): String? {
        if (w in personal || w in kept || w in held) return null
        val spelled = apostrophes[w] ?: return null
        val own = frequency[w] ?: 0
        val gap = (frequency[spelled] ?: 0) - own
        // and always clearly commoner than the plain form: "caesars", "lloyds", "carolinas" stay
        if (gap < APOSTROPHE_MARGIN || (w in valid || own >= OWN_USE_FREQ) && gap < CONTRACTION_GAP) return null
        return spelled
    }

    /** How a lowercase word with an apostrophe is written: "i'm" as "I'm", "david's" as "David's". */
    private fun written(w: String): String {
        if (w.startsWith("i'")) return "I" + w.drop(1)
        cased[w]?.let { return it }
        if (w.endsWith("'s")) nameForm(w.dropLast(2))?.let { return "$it's" }
        return canonical[w] ?: w
    }

    /** Enumerate the same keyboard edits for baseline ranking and evidence-aware repair. */
    internal fun visitSingleEdits(word: String, grid: KeyGrid, offer: (String, LetterEdit, Int) -> Boolean): Boolean {
        for (i in word.indices) {
            val c = word[i]
            if (c in 'a'..'z') for (other in 'a'..'z') if (grid.neighbors(c, other)) {
                if (!offer(word.substring(0, i) + other + word.substring(i + 1), LetterEdit.NEIGHBOR, i)) return false
            }
            if (word.length >= 3 && !offer(word.removeRange(i, i + 1), LetterEdit.EXTRA, i)) return false
            if (i + 1 < word.length && c != word[i + 1] &&
                !offer(word.substring(0, i) + word[i + 1] + c + word.substring(i + 2), LetterEdit.SWAP, i)) return false
        }
        for (i in 0..word.length) for (c in 'a'..'z') {
            if (!offer(word.substring(0, i) + c + word.substring(i), LetterEdit.MISSING, i)) return false
        }
        return true
    }

    /**
     * Immutable indexes can be searched without blocking main-thread prefix lookups. A long word
     * ([DEEP_MIN_LENGTH] up) is searched a slip deeper too, its first letter kept: "respceovely" is
     * three slips from "respectively" (a swap, a missed letter and the key beside), and long words
     * are where slips pile up. [correct] keeps only the ones close enough to put in.
     */
    fun expandedCandidates(word: String, edits: Int = 2): List<String> {
        val own = synchronized(this) { overlay }
        val w = normalize(word)
        val deep = if (edits == 2 && w.length >= DEEP_MIN_LENGTH) index.near(w, 3, firstFixed = true, budget = DEEP_BUDGET) else emptyList()
        return (index.near(w, edits) + own.near(w, edits) + deep).distinct()
    }

    @Synchronized fun explicitlyKept(word: String): Boolean = normalize(word).let { it in kept || it in personal }

    /** A short dictionary/name candidate list; native scoring happens after releasing this lock. */
    fun contextCandidates(word: String, predictions: List<String>): List<String> {
        val near = expandedCandidates(word, if (word.length >= 6) 2 else 1)
        val (names, saved) = synchronized(this) { personalCase to kept.toSet() }
        return (ContextTypingCheck.grammaticalAlternatives(word) + predictions + near.sortedByDescending { frequency[it] ?: 0 }).asSequence()
                .map { normalize(it) }.distinct()
                .filter { it != normalize(word) && (it in real || it in names || it in saved) }
                .filter { ContextTypingCheck.candidateFits(word, it) }
                .take(12).map { names[it] ?: canonical[it] ?: it }.toList()
    }

    private fun editCost(from: String, to: String, taps: List<Tap?>, grid: KeyGrid): Float {
        val rows = Array(from.length + 1) { FloatArray(to.length + 1) }
        for (i in 0..from.length) rows[i][0] = i * EXTRA_COST
        for (j in 0..to.length) rows[0][j] = j * MISSED_COST
        for (i in 1..from.length) for (j in 1..to.length) {
            val a = from[i - 1]; val b = to[j - 1]
            val touch = if (a in 'a'..'z' && b in 'a'..'z') taps[i - 1]?.let {
                (grid.fit(it, a) - grid.fit(it, b)).let { d -> val c = T.tapFitClamp.v; d.coerceIn(-c, c) }
            } ?: 0f else 0f
            val substitution = if (a == b) 0f else (if (grid.neighbors(a, b)) T.autocorrectSubNeighborCost.v else T.autocorrectSubFarCost.v) + touch
            rows[i][j] = minOf(rows[i - 1][j] + EXTRA_COST, rows[i][j - 1] + MISSED_COST,
                rows[i - 1][j - 1] + substitution)
            if (i > 1 && j > 1 && a == to[j - 2] && from[i - 2] == b)
                rows[i][j] = minOf(rows[i][j], rows[i - 2][j - 2] + SWAP_COST)
        }
        return rows[from.length][to.length]
    }

    /**
     * What turning [word] into [candidate] costs by the taps, while that's still a slip: no more
     * than about one ordinary slip for every two letters (and [MAX_SLIP_COST] in all, for short
     * words). Null past that, or when the taps don't match the word.
     */
    internal fun slipCost(word: String, candidate: String, taps: List<Tap?>, grid: KeyGrid): Float? {
        val w = normalize(word)
        if (taps.size != w.length) return null
        val ceiling = maxOf(MAX_SLIP_COST, SLIP_COST_PER_LETTER * w.length)
        return editCost(w, normalize(candidate), taps, grid).takeIf { it <= ceiling }
    }

    /** Generate bounded single edits by membership lookup; tap certainty never vetoes adjacency. */
    @Synchronized fun correct(word: String, taps: List<Tap?>, grid: KeyGrid,
        lm: ((List<String>) -> FloatArray?)? = null, realWordsToo: Boolean = true, expanded: List<String> = emptyList()): String? {
        val w = normalize(word)
        lastReason = TypingDiagnostics.Event.INELIGIBLE
        if (w.length !in 2..MAX_TOKEN || taps.size != w.length || w.any { it !in 'a'..'z' && it != '\'' }) return null
        // Persisted passive counts deliberately do not participate in this protection check.
        if (w in kept || w in personal || w in real) { lastReason = TypingDiagnostics.Event.PROTECTED; return null }
        // a contraction typed without its apostrophe is spelled out on its own ([contraction]), not corrected
        if (spelledOut(w) != null) { lastReason = TypingDiagnostics.Event.PROTECTED; return null }
        legacy?.let { lastReason = TypingDiagnostics.Event.LEGACY; return it.correct(word, taps, grid, lm, realWordsToo) }
        val out = HashMap<String, Candidate>()
        fun offer(slip: String, cost: Float) {
            if (slip == w) return
            var c = slip
            var freq = editFrequency(slip)
            if (freq < MIN_FREQ) {
                // its apostrophe left out as well as the slip ("dpnt"): the contraction it spells
                c = spelledOut(slip) ?: return
                freq = frequency[c] ?: return
                if (freq < MIN_FREQ) return
            }
            val candidate = Candidate(c, cost, freq)
            if (candidate.score > (out[c]?.score ?: Float.NEGATIVE_INFINITY)) out[c] = candidate
        }
        visitSingleEdits(w, grid) { candidate, edit, i ->
            val cost = when (edit) {
                LetterEdit.NEIGHBOR -> T.autocorrectSubNeighborCost.v + (taps[i]?.let { val c = T.tapFitClamp.v; (grid.fit(it, w[i]) - grid.fit(it, candidate[i])).coerceIn(-c, c) } ?: 0f)
                LetterEdit.EXTRA -> EXTRA_COST
                LetterEdit.SWAP -> SWAP_COST
                LetterEdit.MISSING -> MISSED_COST
            }
            offer(candidate, cost)
            true
        }
        // a slip search reaching further is still held to what a slip is ([slipCost])
        for (candidate in expanded) slipCost(w, candidate, taps, grid)?.let { offer(candidate, it) }
        val ranked = out.values.sortedWith(compareByDescending<Candidate> { it.score }.thenBy { it.word }).take(MAX_CANDIDATES)
        lastReason = if (out.size > MAX_CANDIDATES) TypingDiagnostics.Event.CAP_REACHED else TypingDiagnostics.Event.NO_CANDIDATE
        if (ranked.isEmpty()) return null
        fun local(): String? {
            if (ranked[0].score - (ranked.getOrNull(1)?.score ?: Float.NEGATIVE_INFINITY) < MARGIN) {
                lastReason = TypingDiagnostics.Event.AMBIGUOUS; return null
            }
            lastReason = if (out.size > MAX_CANDIDATES) TypingDiagnostics.Event.CAP_REACHED else TypingDiagnostics.Event.LOCAL
            return caseLike(word, shown(ranked[0].word))
        }
        if (lm == null) return local()
        val candidates = ranked.take(LM_CANDIDATES)
        val scores = lm(candidates.map { it.word })?.takeIf { it.size == candidates.size && it.all(Float::isFinite) } ?: return local()
        val contextual = candidates.indices.sortedByDescending { scores[it] - candidates[it].cost + LM_FREQ_WEIGHT * lnWeight(candidates[it].freq) }
        fun score(i: Int) = scores[i] - candidates[i].cost + LM_FREQ_WEIGHT * lnWeight(candidates[i].freq)
        if (contextual.size > 1 && score(contextual[0]) - score(contextual[1]) < MARGIN) return local()
        lastReason = TypingDiagnostics.Event.CONTEXTUAL
        return caseLike(word, shown(candidates[contextual[0]].word))
    }
    @Synchronized fun known(word: String): Boolean = normalize(word).let { it in real || it in personal || it in kept }

    /**
     * How [word] is written, when it was typed in lowercase (or just its first letter capital) and
     * is a name, place, month, language or abbreviation: "english" as "English", "fyi" as "FYI",
     * "iphone" as "iPhone". Null when it's already so, or when the lowercase form is an ordinary
     * word too ("may", "march", "us", "china").
     */
    @Synchronized fun properCase(word: String): String? {
        val w = normalize(word)
        if (w.isEmpty() || w in held || w in lower) return null
        val typedPlain = word == w || word == w.replaceFirstChar { it.uppercaseChar() }
        if (!typedPlain) return null
        // a name's possessive typed without its apostrophe ("davids", "allisons"): put as "David's"
        val form = possessive(w) ?: nameForm(w) ?: return null
        return form.takeIf { it != word && !(word[0].isUpperCase() && it == w) }
    }

    /**
     * How [w] (lowercase) is written when it's a name, place, brand or abbreviation; null for an
     * ordinary word. Your own dictionary's capitals win ("Sara", "Shah") unless the lowercase word is
     * a common ordinary one; then the casing list, where the lowercase isn't an ordinary word too
     * ("Allison"), or always for its forced forms ("John").
     */
    private fun nameForm(w: String): String? {
        personalCase[w]?.let { p ->
            if (p.any(Char::isUpperCase) && normalize(p) == w && !(w in valid && (frequency[w] ?: 0) >= PERSONAL_CASE_MAX_FREQ)) return p
        }
        forced[w]?.let { return it }
        if (w in valid || w in personal) return null
        return cased[w] ?: canonical[w]?.takeIf { it.any(Char::isUpperCase) }
    }

    /** "davids" as "David's": a name with an s on it that isn't itself a word or a commoner name. */
    private fun possessive(w: String): String? {
        if (w.length < 4 || !w.endsWith('s') || w.endsWith("ss") || w in valid) return null
        val base = w.dropLast(1)
        val name = nameForm(base)?.takeIf { it.first().isUpperCase() && it.drop(1).any(Char::isLowerCase) } ?: return null
        val own = base in personal
        val baseFreq = frequency[base] ?: 0
        // "Davids" (rare) is David's; "Mars" or "Jesus" are their own names
        if (!own && (baseFreq < POSSESSIVE_NAME_FREQ || baseFreq < (frequency[w] ?: 0) + POSSESSIVE_GAP)) return null
        return "$name's"
    }

    /**
     * [word] typed without its apostrophe, put right: "wheres" as "where's", "todays" as "today's",
     * "hed" as "he'd", and a far rarer word than its contraction ("wont" as "won't"). Null for an
     * ordinary word that's common in its own right ("its", "ill", "well": [com.ryderdavid.voicebar.KeyFixes.inContext]).
     */
    @Synchronized fun contraction(word: String): String? {
        val w = normalize(word)
        if (w.length !in 2..MAX_TOKEN || !w.all { it in 'a'..'z' }) return null
        val spelled = spelledOut(w) ?: return null
        return caseLike(word, written(spelled))
    }

    /** Listed often enough to be a word by use ([bar]; two letters need [SHORT_KNOWN_FREQ]), and not a misspelling people make. */
    private fun usedEnough(w: String, f: Int, bar: Int): Boolean = w !in NOT_WORDS && com.ryderdavid.voicebar.KeyFixes.fix(w) == null &&
        when (w.length) { 0, 1 -> false; 2 -> f >= maxOf(bar, SHORT_KNOWN_FREQ); else -> f >= bar }
    @Synchronized fun keep(word: String) {
        legacy?.keep(word)
        if (word.isBlank()) return
        val w = normalize(word)
        held -= w
        kept += w
        typed[w] = maxOf(typed[w] ?: 0, KNOWN_TYPED)
        rebuildOverlay()
    }
    /**
     * [typed] was put back with ⌫ right after a fix to [fixed]. The first time, it's left as typed
     * until the keyboard restarts (⌫ is often just the start of deleting it); put back again later,
     * it's kept for good. Returns whether it's now kept for good.
     */
    @Synchronized fun undone(typed: String, fixed: String): Boolean {
        val w = normalize(typed)
        if (w.isBlank() || w.any { it.isDigit() }) return false
        val recase = normalize(fixed) == w
        val n = ((undoneTimes[w] ?: 0) + 1).coerceAtMost(100)
        undoneTimes[w] = n
        if (n >= KEEP_AFTER_UNDOS) {
            if (recase) lower += w else keep(typed)
            held -= w
            rebuildOverlay()
            return true
        }
        if (w !in kept) { held += w; kept += w; rebuildOverlay() }
        return false
    }

    /**
     * Drops kept words that look like slips of a common word ("roght", "laotop"), kept by a single
     * ⌫ under the old rule. Returns what was dropped.
     */
    @Synchronized fun dropSlipKeeps(grid: KeyGrid? = null): List<String> {
        val dropped = kept.filter { w ->
            w !in held && w !in personal && w !in frequency && ' ' !in w && (w.any { it.isDigit() } ||
                (w.length >= 3 && w.all { it in 'a'..'z' } && nearCommon(w)))
        }
        if (dropped.isEmpty()) return dropped
        kept -= dropped.toSet()
        for (w in dropped) typed.remove(w)
        rebuildOverlay()
        return dropped.sorted()
    }

    /** Whether [w] is one slip (a letter more, less, swapped or changed) from a common word. */
    private fun nearCommon(w: String): Boolean {
        fun common(c: String) = c != w && c in valid && (frequency[c] ?: 0) >= SLIP_KEEP_COMMON
        for (i in w.indices) {
            if (common(w.removeRange(i, i + 1))) return true
            if (i + 1 < w.length && common(w.substring(0, i) + w[i + 1] + w[i] + w.substring(i + 2))) return true
            for (c in 'a'..'z') if (common(w.substring(0, i) + c + w.substring(i + 1))) return true
        }
        for (i in 0..w.length) for (c in 'a'..'z') if (common(w.substring(0, i) + c + w.substring(i))) return true
        return false
    }

    @Synchronized fun learn(word: String) {
        legacy?.learn(word)
        if (word.length !in 2..MAX_TOKEN || word.any { !it.isLetter() && it != '\'' }) return
        val w = normalize(word)
        typed[w] = ((typed[w] ?: 0) + 1).coerceAtMost(1000000)
        if (typed.size > MAX_TYPED) typed.entries.minByOrNull { it.value }?.let { typed.remove(it.key) }
        // Unknown passive words retain their counts for migration, but gain neither protection nor completions.
        rebuildOverlay()
    }
    @Synchronized fun save(): String = JSONObject(typed as Map<*, *>).put(KEPT_KEY, org.json.JSONArray((kept - held).sorted()))
        .put(UNDONE_KEY, JSONObject(undoneTimes as Map<*, *>)).put(LOWER_KEY, org.json.JSONArray(lower.sorted())).toString()
    @Synchronized fun load(json: String?) {
        legacy?.load(json)
        typed.clear(); kept.clear(); held.clear(); undoneTimes.clear(); lower.clear()
        runCatching {
            val o = JSONObject(json ?: "{}")
            for (k in o.keys()) when (k) {
                KEPT_KEY -> o.getJSONArray(k).let { a -> for (i in 0 until a.length()) kept += normalize(a.getString(i)) }
                LOWER_KEY -> o.getJSONArray(k).let { a -> for (i in 0 until a.length()) lower += normalize(a.getString(i)) }
                UNDONE_KEY -> o.getJSONObject(k).let { u -> for (w in u.keys()) undoneTimes[w] = u.getInt(w) }
                else -> typed[k] = o.getInt(k).coerceIn(0, 1000000)
            }
        }
        rebuildOverlay()
    }

    companion object {
        const val MAX_TYPED = 1000
        const val MAX_TOKEN = 48
        const val MAX_CANDIDATES = 64

        /** Each time you've typed a word counts as much as a fairly common word (about "said"). */
        val FREQ_TYPED get() = T.autocorrectTypedWordWeight.v

        /** A word's share of use from its 0-to-255 score: each 46 is about ten times as common. */
        fun weight(freq: Int): Double = Math.pow(10.0, freq / 46.0)
        /** The natural log of [weight]. */
        fun lnWeight(freq: Int): Float = (freq / 46.0 * Math.log(10.0)).toFloat()

        /** Legacy minimum usage count retained for explicit keeps; passive counts never protect spelling. */
        const val KNOWN_TYPED = 2
        /** A word at least this common in the list is never corrected (below, it may be a misspelling). */
        val KNOWN_FREQ get() = T.autocorrectKnownFreq.v
        /** Rarer words than this aren't offered as corrections. */
        val MIN_FREQ get() = T.autocorrectMinFreq.v
        /** How much a word's commonness counts (per natural log of its frequency) against a slip's cost. */
        val FREQ_WEIGHT get() = T.autocorrectFreqWeight.v
        /** One letter's hit can't be given up by more than this (about a tap in the middle of the key beside it). */
        val MAX_LETTER_COST get() = T.autocorrectMaxLetterCost.v
        /** Nor the word's hits in all, more than this. */
        val MAX_SLIP_COST get() = T.autocorrectMaxSlipCost.v
        val SWAP_COST get() = T.autocorrectSwapCost.v
        val EXTRA_COST get() = T.autocorrectExtraCost.v
        val MISSED_COST get() = T.autocorrectMissedCost.v
        /** With a language model: the likeliest this many corrections (by the taps) are weighed in context. */
        val LM_CANDIDATES get() = T.autocorrectLmCandidates.v
        /** How much the model's say counts (per natural log), against the taps' (whose costs are natural logs too). */
        const val LM_WEIGHT = 1.0f
        /** And how common a word is, a little (the model mostly knows that already). */
        val LM_FREQ_WEIGHT get() = T.autocorrectLmFreqWeight.v
        /** A real word gives way only to one this much likelier, taps and context together (about 20 times). */
        val WORD_LM_MARGIN get() = T.autocorrectWordLmMargin.v
        /** A word rare in the list (often a misspelling, like "teh"), to one this much likelier. */
        const val LISTED_LM_MARGIN = 1.5f
        /** In what [save] writes: the words put back after a fix, beside the counts. */
        private const val KEPT_KEY = "\u0000kept"
        private const val UNDONE_KEY = "\u0000undone"
        private const val LOWER_KEY = "\u0000lower"
        /** Put back this many times after a fix, a word is kept as typed for good. */
        const val KEEP_AFTER_UNDOS = 2
        /** A kept word one slip from a word at least this common is taken for a kept slip ([dropSlipKeeps]). */
        const val SLIP_KEEP_COMMON = 100
        /** Apostrophe words rarer than this aren't spelled out from their plain form. */
        const val MIN_APOSTROPHE_FREQ = 5
        /** A plain form this common is a word in its own right (a name, "williams"), whatever the spelling list says. */
        const val OWN_USE_FREQ = 30
        /** An apostrophe form is read into a plain one only when it's at least this much commoner. */
        const val APOSTROPHE_MARGIN = 10
        /** A two-letter piece of a split must be at least this common: "to", "of", "my", "am", not "lo" or "um". */
        const val SHORT_PART_FREQ = 160
        /** A word that's ordinary in its own right gives way to its contraction only when that's this much commoner ("wont"). */
        const val CONTRACTION_GAP = 55
        /** Your dictionary's capitals don't apply to a lowercase word this common ("will", "hope"). */
        const val PERSONAL_CASE_MAX_FREQ = 120
        /** A possessive is read into "davids" only from a name this common ... */
        const val POSSESSIVE_NAME_FREQ = 40
        /** ... and this much commoner than the word with the s. */
        const val POSSESSIVE_GAP = 20

        /** For showing a lowercase word that needs a capital I: "i'm" as "I'm". */
        internal fun shown(w: String): String = if (w.startsWith("i'")) "I" + w.drop(1) else w

        /** The number row over the letter keys: 1 over q, 2 over w, ... 0 over p. */
        val DIGIT_LETTERS = mapOf('1' to 'q', '2' to 'w', '3' to 'e', '4' to 'r', '5' to 't', '6' to 'y', '7' to 'u', '8' to 'i', '9' to 'o', '0' to 'p')

        /** The bottom row: a letter typed for a space is the commonest space slip, b and n above all. */
        const val SPACE_NEIGHBORS = "bnvmcxz"

        /** What a slip to this bottom-row key costs: the keys under the thumbs' reach of space are nearly free. */
        fun spaceSlipCost(c: Char): Float = when (c) { 'b', 'n' -> T.spaceSlipBn.v; 'v', 'm' -> T.spaceSlipVm.v; 'c' -> T.spaceSlipC.v; else -> T.spaceSlipOther.v }
        /** A missed space splits a word only into parts this common (about "typed"). */
        val SPLIT_FREQ get() = T.spaceSplitFreq.v
        /** And costs this much against a split at a letter above space. */
        val MISSED_SPACE_COST get() = T.spaceMissedCost.v
        /** A run-together word is cut into at most this many words, searching at most this many cuts. */
        val MAX_SPLIT_PARTS get() = T.spaceMaxSplitParts.v
        const val SPLIT_SEARCH_BUDGET = 4000
        /** A space where a letter should be (not one of the keys just above it): the letter went missing there. */
        val SPACE_FOR_LETTER_COST get() = T.spaceForLetterCost.v
        /** A key beside the meant one, when there's no tap to say how far off it was. */
        val NEIGHBOR_SLIP_COST get() = T.autocorrectNeighborSlipCost.v

        /** Two-letter listed words are words by use only this common ("tv", "uk", "dr"; not "pn"). */
        val SHORT_KNOWN_FREQ get() = T.autocorrectShortKnownFreq.v
        /** Common misspellings the usage list has picked up: never words by use. */
        val NOT_WORDS = setOf("alot", "teh", "recieve", "becuase", "definately", "seperate", "wierd", "untill", "thier", "occured")
        /** Long words ([DEEP_MIN_LENGTH] letters up) are searched three slips deep, within this many steps. */
        val DEEP_MIN_LENGTH get() = T.autocorrectDeepMinLength.v
        const val DEEP_BUDGET = 40000
        /** A correction's slips can cost at most this much a letter (about one ordinary slip in two letters). */
        val SLIP_COST_PER_LETTER get() = T.autocorrectSlipCostPerLetter.v

        /** The best correction has to beat the next by this much. */
        val MARGIN get() = T.autocorrectMargin.v
        /** And a listed word, by this much. */
        const val LISTED_MARGIN = 2.0f

        /** Words whose "'s" is a contraction ("it's", "that's", "let's"), not a possessive: their s-forms may change. */
        private val S_CONTRACTIONS = setOf("it", "he", "she", "that", "what", "who", "there", "here", "where", "let",
            "how", "when", "why", "everyone", "everybody", "someone", "somebody", "nobody")

        /**
         * Whether [to] is [from], a plural, made possessive: "years" to "year's" or "years'". Nothing
         * automatic may do that ("in the last 30 years"); only an apostrophe typed or swiped puts one in.
         * "its" to "it's" isn't this: that's a contraction.
         */
        fun pluralMadePossessive(from: String, to: String): Boolean {
            val f = from.lowercase(Locale.ROOT).replace('’', '\'')
            val t = to.lowercase(Locale.ROOT).replace('’', '\'')
            if (f.length < 3 || !f.endsWith('s') || '\'' in f || !f.all { it.isLetter() }) return false
            val base = f.dropLast(1)
            return base !in S_CONTRACTIONS && (t == "$base's" || t == "$f'")
        }

        /**
         * [after] with every word that would turn a plural of [before] possessive ([pluralMadePossessive])
         * put back as it was, when the plural is a word ([known]). Only where both have the same words,
         * one for one; otherwise [after] as it is.
         */
        fun keepPlurals(before: String, after: String, known: (String) -> Boolean): String {
            val token = Regex("[\\p{L}'’]+")
            val old = token.findAll(before).toList(); val new = token.findAll(after).toList()
            if (old.size != new.size) return after
            var out = after
            for (i in new.indices.reversed()) {
                val was = old[i].value; val now = new[i].value
                if (pluralMadePossessive(was, now) && known(was)) out = out.replaceRange(new[i].range, caseLike(now, was))
            }
            return out
        }

        /** Words that count more than one: after them a plural is meant ("30 years", "two days"), never a possessive. */
        private val COUNTS = setOf("two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve",
            "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen", "twenty", "thirty", "forty",
            "fifty", "sixty", "seventy", "eighty", "ninety", "hundred", "thousand", "million", "billion", "dozen",
            "several", "many", "few", "couple", "multiple", "numerous", "both")

        /** Whether the last word of [left] counts more than one ("30", "thirty", "several"): a plural follows it. */
        fun afterACount(left: String): Boolean {
            val last = left.trimEnd().substringAfterLast(' ').trim('(', '"', '“', ',').lowercase(Locale.ROOT)
            if (last.isEmpty()) return false
            if (last.all { it.isDigit() || it == ',' || it == '.' }) return last.any { it.isDigit() } && last.trimStart('0') != "1"
            return last in COUNTS || last.endsWith("ty") && last.removeSuffix("ty") in setOf("twen", "thir", "for", "fif", "six", "seven", "eigh", "nine")
        }

        /** [word] in the case [prefix] was typed in: capitalized, all capitals, or as the word has it. */
        fun caseLike(prefix: String, word: String): String = when {
            prefix.length > 1 && prefix.all { !it.isLetter() || it.isUpperCase() } -> word.uppercase()
            prefix[0].isUpperCase() -> word.replaceFirstChar { it.uppercaseChar() }
            else -> word
        }

        /** The word being typed: the letters (and apostrophes) right before the cursor. */
        fun currentWord(before: CharSequence?): String {
            val s = before?.toString() ?: return ""
            var i = s.length
            while (i > 0 && (s[i - 1].isLetter() || s[i - 1] == '\'' || s[i - 1] == '’')) i--
            return s.substring(i)
        }

        /**
         * [typed] right after the [swiped] word (the cursor still at its end) starts a new word, as
         * the swipe itself would have: a space goes in first. Letters and digits only; punctuation
         * still follows the word directly.
         */
        fun spaceAfterSwipe(before: CharSequence?, swiped: String?, typed: String): Boolean =
            swiped != null && typed.length == 1 && typed[0].isLetterOrDigit() && currentWord(before) == swiped

        /**
         * How much ⌫ takes back right after a swipe, as Gboard does: all of what the swipe [added]
         * (the word, and the space it put before it) when the text before the cursor still ends
         * with it; 0 (one letter, as usual) when it doesn't.
         */
        fun swipeToDelete(before: CharSequence?, added: String?): Int =
            if (!added.isNullOrEmpty() && before != null && before.endsWith(added)) added.length else 0
    }
}
