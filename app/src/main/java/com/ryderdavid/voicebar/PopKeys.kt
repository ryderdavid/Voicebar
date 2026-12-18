package com.ryderdavid.voicebar

import com.ryderdavid.voicebar.tuning.T

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.view.HapticFeedbackConstants
import android.view.inputmethod.EditorInfo
import androidx.core.graphics.ColorUtils
import com.ryderdavid.voicebar.voice.KeyGrid
import com.ryderdavid.voicebar.voice.TapEvidence
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Voicebar's own keyboard: a full QWERTY that pops up from ABC and takes over the bar's row too,
 * so its bottom row (?123, comma, space, period, ↵) is where the thumbs already are. Pull the
 * handle down to put the bar back (hold it still instead and it's a grip that sets the keyboard's
 * height). Hold comma for a small D-pad: slide up to the gear (Settings), left to the smiley
 * (emoji), right to cycle an entered word's suggestions when there's one.
 * On the symbol pages, ⋮ opens the menu and its hold switches to Gboard.
 * While swiping, the comma is the apostrophe: a dip down to it spells the word with one ("we'll").
 * Hold space for the cursor pad (the voice bar's, over the letters): drag to move, hold to select,
 * and the edit chips above it; ABC goes back to the letters. Emoji is also what a comma hold let go
 * without sliding opens:
 * recent emoji, then each group in one scrolling grid, its tabs along the bottom row, and a hold on
 * an emoji that takes one for its skin tones (remembered).
 * Suggestions across the top; shift (tap once, double-tap to lock) and the field's own
 * capitals; ?123 and =\< pages; hold a key for its accents or number and slide to one; slide on
 * space to move the cursor; hold ⌫ to keep deleting; a second thumb types the first thumb's key at
 * once. One-handed ([hand]), the keys draw in toward one edge and the room beside them holds two
 * keys of their own: back to full width, and over to the other side. It lays itself out in the
 * panel [DockView] gives it, draws itself and takes its touches; what it types goes through [Host].
 */
class PopKeys(private val host: Host) {
    interface Host {
        fun dp(v: Float): Float
        fun post(r: Runnable, delayMs: Long)
        fun cancel(r: Runnable)
        fun invalidate()
        fun haptic(type: Int)
        /** Type [text] at the cursor (a character, or a space). */
        fun type(text: String)
        fun typeTap(text: String, evidence: TapEvidence) {
            if (evidence.emitted != ' ') letterTap(evidence.measured, evidence.layout)
            type(text)
        }
        fun tapLayoutChanged() {}
        fun spacePressed() {}
        fun spaceReleased() {}
        /** ⌫, ↵, and the cursor moves of a slide on space. */
        fun key(key: Bar.Key, repeat: Boolean)
        /** A suggestion was tapped: it replaces the word being typed. */
        fun suggest(word: String)
        fun suggest(choice: StripChoice) = suggest(choice.text)
        /** Whether a shortcut row key in the strip can act now (Cut and Copy need a selection, Paste a clip). */
        fun quickEnabled(key: QuickKey): Boolean = true
        /** Whether a shortcut row key is lit (the voice filter, while it's on). */
        fun quickLit(key: QuickKey): Boolean = false
        /** Back to the voice bar (the handle pulled down). */
        fun voice() {}
        fun close()
        /** The ⋮ key: the bar's menu, rising from [anchor] (the key, in bar coordinates). */
        fun menu(anchor: android.graphics.RectF)
        /** Hand the field over to Gboard. */
        fun gboard()
        /**
         * A swipe across the letters: its [points] and the a-to-z key centers ([keys], x, y pairs),
         * both in the [0, 1] frame of the letter rows. [caps]: 0 none, 1 a capital, 2 all capitals.
         * [apostrophe]: it dipped down to the comma, the apostrophe while swiping (that detour is
         * already cut out of [points]).
         */
        fun swipe(points: List<com.ryderdavid.voicebar.swipe.SwipeDecoder.Point>, keys: FloatArray, caps: Int, apostrophe: Boolean) {}
        /** Cycle selected from the comma hold: the word just entered becomes its next suggestion. */
        fun cycle() {}
        /** The comma hold's gear: Voicebar's settings. */
        fun settings() {}
        /** The cleanup key (the space bar's right end after a pause, [clean]): clean up what's typed. */
        fun cleanup() {}
        /**
         * A letter is about to be typed by a tap: where the finger came down ([tap]) and where the
         * letter keys are ([grid]), so autocorrect can weigh what else it might have been.
         */
        fun letterTap(tap: com.ryderdavid.voicebar.voice.Tap, grid: com.ryderdavid.voicebar.voice.KeyGrid) {}
        /** The keyboard's height above the bar, in dp, and how far the grip may take it. */
        fun keysHeight(): Float = DEFAULT_HEIGHT_DP
        fun heightRange(): ClosedFloatingPointRange<Float> = MIN_HEIGHT_DP..MAX_HEIGHT_DP
        /** The grip dragged: the keyboard's height is now [dp]; [done] when it's let go (keep it). */
        fun resizeTo(dp: Float, done: Boolean) {}
        /** One-handed was changed from the keyboard's own keys: to [hand], or full width when null (keep it). */
        fun handChanged(hand: Hand?) {}
        /** The strip's offer ([offer]) was answered: yes, or ✕. */
        fun offer(yes: Boolean) {}
        /** The cursor pad (space held), as the voice bar's pad drives it: a drag started, moved, ended. */
        fun stickStart() {}
        fun stickStep(cols: Int, lines: Int, selecting: Boolean) {}
        /** A drag let go (not selecting): the cursor goes where it was aimed. */
        fun stickTap() {}
        /** Held still: a selection starts at the cursor. */
        fun stickSelect() {}
        fun stickEnd() {}
        /** One of the cursor pad's chips: select all, cut, copy, paste, delete. */
        fun edit(action: Bar.EditAction) {}
        fun hasSelection(): Boolean = false
        fun canPaste(): Boolean = true
        /** An app string (the pad's labels). */
        fun string(res: Int): String = ""
        /** The emoji panel's emoji (null: no panel), and what it remembers (recents, tones). */
        fun emoji(): EmojiSet? = null
        fun emojiMemory(): EmojiMemory? = null
    }

    /** [CURSOR]: the cursor pad (space held) in the letters' place, over the bottom row. */
    enum class Page { LETTERS, NUMBERS, SYMBOLS, PAD, CURSOR, EMOJI }
    /** A field for numbers, by what it takes: its number pad's extra keys differ. */
    enum class Pad { NUMBER, PHONE, DATETIME }
    enum class Shift { OFF, ONCE, LOCK }
    enum class Kind { CHAR, SHIFT, BACK, ENTER, PAGE, SPACE, SPACER, MENU, HAND_FULL, HAND_MOVE, EMOJI_TAB }
    /** The cleanup key: not there, ready for a tap, or its cleanup under way. */
    enum class Clean { OFF, READY, BUSY }
    enum class Hand { LEFT, RIGHT }

    class Key(val kind: Kind, val label: String, val sub: String = "", val flex: Float = 1f, val to: Page? = null) {
        val rect = RectF()
    }

    var page = Page.LETTERS
        private set

    /**
     * The field takes numbers (a quantity, a phone number, a date): the keyboard opens on a number
     * pad ([Page.PAD]), and ?123 on the letters comes back to it. Null for text.
     */
    var pad: Pad? = null
        set(v) { if (field == v) return; field = v; build(); host.invalidate() }
    var shift = Shift.OFF
        private set

    /** The field wants a capital here (the start of a sentence), as the service last said. */
    var autoCap = false
        set(v) { if (!v) autoOff = false; field = v; host.invalidate() }
    /** Shift was tapped to turn the field's capital off, until the field stops asking for one. */
    private var autoOff = false

    private var suggestionLabels: List<String> = emptyList()
    private var structuredSuggestions = false
    var suggestions: List<String>
        get() = suggestionLabels
        set(v) { suggestionLabels = v; stripChoices = emptyList(); structuredSuggestions = false; host.invalidate() }
    var stripChoices: List<StripChoice> = emptyList()
        private set

    /** One extension suggestion alone: it takes the whole strip, and a tap anywhere on it takes it. */
    private val wideChoice get() = structuredSuggestions && stripChoices.size == 1 && stripChoices[0].role == StripChoice.Role.EXTENSION && stripChoices[0].label == null

    /** The login strip: labeled chips (Main, Site) and the password manager's button, in a taller strip. */
    val labeledStrip get() = structuredSuggestions && stripChoices.any { it.label != null }
    private val stripDp get() = if (labeledStrip) LABELED_STRIP_DP else STRIP_DP

    /** An empty field's shortcut row keys (voicebar-vnp1): the strip parted into one equal cell per key, in order. */
    private val quickStrip get() = structuredSuggestions && stripChoices.isNotEmpty() && stripChoices.all { it.role == StripChoice.Role.QUICK }

    /** Strip cell [i]: one of the three word cells, or the [i]th shortcut key's cell. */
    private fun slotRect(i: Int): RectF = if (quickStrip || labeledStrip) quickCell(i) else slots.getOrNull(i) ?: EMPTY_RECT

    /** How far the login strip is slid sideways, in px (0 = the first chip at the left edge). */
    private var stripScroll = 0f

    /** A labeled chip's width, which is never more than it needs (the room is shared only when there's plenty), and how far the row can slide. */
    private fun labeledWidths(): Pair<Float, Float> {
        val button = host.dp(PASSWORDS_BUTTON_DP)
        val buttons = stripChoices.count { it.passwords }
        val chips = stripChoices.count { !it.passwords }.coerceAtLeast(1)
        val chipW = max(host.dp(LABELED_CHIP_DP), (strip.width() - buttons * button) / chips).coerceAtMost(host.dp(LABELED_CHIP_MAX_DP))
        val total = chipW * stripChoices.count { !it.passwords } + buttons * button
        return chipW to max(0f, total - strip.width())
    }

    private fun quickCell(i: Int): RectF {
        if (labeledStrip) {
            val (chipW, _) = labeledWidths()
            var x = strip.left - stripScroll
            for (k in 0 until i) x += if (stripChoices[k].passwords) host.dp(PASSWORDS_BUTTON_DP) else chipW
            return RectF(x, strip.top, x + if (stripChoices[i].passwords) host.dp(PASSWORDS_BUTTON_DP) else chipW, strip.bottom)
        }
        val w = strip.width() / stripChoices.size.coerceAtLeast(1)
        return RectF(strip.left + i * w, strip.top, strip.left + (i + 1) * w, strip.bottom)
    }

    fun showStripChoices(choices: List<StripChoice>) {
        stripChoices = choices
        stripScroll = if (labeledStrip) stripScroll.coerceIn(0f, labeledWidths().second) else 0f
        suggestionLabels = choices.map { it.text }
        structuredSuggestions = true
        host.invalidate()
    }

    var correctionPending = false
        set(v) { field = v; host.invalidate() }

    /** voicebar-c1w: the password manager's chips lie over the strip, so it draws nothing of its own. */
    var stripHidden = false

    /** The strip's bounds, in the keyboard's coordinates. */
    val stripBounds: RectF get() = RectF(strip)

    /**
     * An offer across the suggestions in their place ("Always “words” for “wires”?"): a tap takes
     * it, ✕ at its start declines it. Null for the suggestions.
     */
    var offer: String? = null
        set(v) { field = v; host.invalidate() }

    /**
     * How likely each letter, a to z, is to come next in the word being typed (they add up to 1),
     * from the word list and your own words; null when no word starts that way. Taps near a letter's
     * edge lean toward the likelier key ([tapKey]).
     */
    var letterOdds: FloatArray? = null

    /** How likely the word being typed ends here, for space against the letters above it ([tapKey]); null to go by place. */
    var spaceOdds: Float? = null

    /**
     * One-handed: the keys against this edge, [ONE_HAND_SHARE] of the panel's width (at most
     * [ONE_HAND_MAX_DP]); null for full width.
     */
    var hand: Hand? = null
        set(v) {
            if (field == v) return
            field = v
            invalidateTapLayout()
            cancel()
            if (!card.isEmpty) layout(card)
            host.invalidate()
        }

    /** Sliding across the letters types a word (swipe typing). */
    var swipeEnabled = true

    /**
     * voicebar-abm: Gboard's number row, 1 to 0 over the letters ([Prefs.NUMBER_ROW]). The panel is a
     * band taller on every page ([numberRowExtraDp]); the letters, ?123 and =\< pages put the row in it
     * (?123 adds a row of symbols where its digits were), so the keys keep their size from page to
     * page; the other pages' upper rows share it. The top letter row's holds then lose their digits.
     */
    var numberRow = false
        set(v) { if (field == v) return; field = v; build(); host.invalidate() }
    /** The number row is up: on, and on the letters, ?123 or =\< page. */
    private val numberRowShown get() = numberRow && (page == Page.LETTERS || page == Page.NUMBERS || page == Page.SYMBOLS)

    /**
     * A word is entered and the strip has others it could be: offer Cycle on the comma hold.
     */
    var cycleReady = false
        set(v) { if (field == v) return; field = v; host.invalidate() }

    /**
     * voicebar-bw3: after typing pauses, the cleanup key (a wand) sits in the suggestion row just left
     * of the microphone, a dead gap between them so a tap meant for one never lands on the other. The
     * suggestions make room for it; that waits until every finger is up.
     */
    var clean = Clean.OFF
        set(v) {
            if (field == v) return
            val relayout = (field == Clean.OFF) != (v == Clean.OFF)
            field = v
            if (relayout) { if (touches.isEmpty()) relayoutForClean() else cleanLayoutPending = true }
            host.invalidate()
        }
    private var cleanLayoutPending = false
    private val cleanShown get() = clean != Clean.OFF && !searching &&
        (page == Page.LETTERS || page == Page.NUMBERS || page == Page.SYMBOLS)
    private fun relayoutForClean() { cleanLayoutPending = false; if (!card.isEmpty) layout(card) }

    /** The field's action (EditorInfo.IME_ACTION_*), for ↵'s icon. */
    var enterAction = EditorInfo.IME_ACTION_UNSPECIFIED
        set(v) { field = v; host.invalidate() }

    /**
     * The voice bar turning into this keyboard, or back (voicebar-aep). [p] runs 0 (the bar) to 1 (the
     * keyboard), a little past 1 while it settles. Keys with a bar button in [from] travel from that
     * button's place and color; the voice pill ([voice]) shrinks into the strip's mic; every other key
     * springs in, nearest [originX], [originY] (ABC) first. Null: just the keyboard.
     */
    class Morph(
        val p: Float, val originX: Float, val originY: Float, val from: Map<Kind, RectF>,
        val fromFill: Int, val fromInk: Int, val voice: RectF?, val voiceFill: Int, val voiceInk: Int,
        /** The sliding sheet's top: new keys show only on it, never over the app above. */
        val clipTop: Float = Float.NEGATIVE_INFINITY,
        /** Below this much of the morph, the travelling keys fade out into the bar's own buttons. */
        val handoff: Float = 0f,
    )
    private fun Morph.near(): Float = if (handoff <= 0f) 1f else (p / handoff).coerceIn(0f, 1f)
    /** The keyboard's top edge where it was last laid out (open), relative to the bar's top. */
    val cardTop get() = card.top
    var morph: Morph? = null
    /** While a key travels from its bar button: how far along it is (0..1), and its face's alpha. */
    private var travel = -1f
    private var travelFace = 1f

    /** How far the handle is pulled down: the panel follows the finger, this much lower. */
    var pull = 0f
        private set
    /** Let go short of closing: the panel eases back up. */
    private val settle = object : Runnable {
        override fun run() {
            pull *= 0.6f
            if (pull < host.dp(0.5f)) pull = 0f else host.post(this, 16L)
            host.invalidate()
        }
    }

    val upper get() = page == Page.LETTERS && (shift != Shift.OFF || (autoCap && !autoOff))

    /** Back to letters, no shift (a new field); the number pad in a field for numbers. */
    fun reset() {
        cancel()
        emojiQuery = null
        page = if (pad != null) Page.PAD else Page.LETTERS
        shift = Shift.OFF
        autoOff = false
        build()
    }

    // ---------------------------------------------------------------- layout

    private val card = RectF()
    private val handle = RectF()
    private val strip = RectF()
    private val voiceButton = RectF()
    /** The cleanup key ([clean]) and, around it, the dead room that keeps it apart from its neighbors. */
    private val cleanButton = RectF()
    private val cleanDead = RectF()
    private val slots = List(3) { RectF() }
    /** The cursor pad's chips (select all, cut, copy, paste, delete) and the pad, on [Page.CURSOR]. */
    private val padChips = List(5) { RectF() }
    private val cursorPad = RectF()
    /** The emoji panel's grid, on [Page.EMOJI], under its search bar ([emojiSearch]). */
    private val emojiGrid = RectF()
    private val emojiSearch = RectF()
    /**
     * Searching emoji: what's typed so far (the keys type here, not into the field, and the strip
     * shows what matches); null when not searching.
     */
    private var emojiQuery: String? = null
    private val searching get() = emojiQuery != null && (page == Page.LETTERS || page == Page.NUMBERS || page == Page.SYMBOLS)
    private var rows: List<List<Key>> = emptyList()
    private var cachedLetterGrid: com.ryderdavid.voicebar.voice.KeyGrid? = null
    /** Where the keys are across the panel: all of it, or one-handed, the part against [hand]'s edge. */
    private var keysLeft = 0f
    private var keysRight = 0f
    /** One-handed, the two keys in the room beside the letters: full width, and the other side. */
    private val handKeys = listOf(Key(Kind.HAND_FULL, "full"), Key(Kind.HAND_MOVE, "move"))

    init { build() }

    private fun chars(s: String, subs: String? = null) = s.mapIndexed { i, c -> Key(Kind.CHAR, c.toString(), subs?.getOrNull(i)?.toString() ?: "") }

    private fun build() {
        invalidateTapLayout()
        val back = Key(Kind.BACK, "⌫", flex = 1.5f)
        val enter = Key(Kind.ENTER, "↵", flex = 1.5f)
        val space = Key(Kind.SPACE, " ", flex = 4f)
        val menu = Key(Kind.MENU, "menu", flex = 1.2f)
        rows = when (page) {
            Page.LETTERS -> (if (numberRow) listOf(chars(NUMBER_ROW)) else emptyList()) + listOf(
                // with the number row up, the digits are a tap away: the top letters' holds drop them
                if (numberRow) chars("qwertyuiop") else chars("qwertyuiop", NUMBER_ROW),
                // Gboard's held symbols (its "long press for symbols"), hinted in each key's corner
                listOf(Key(Kind.SPACER, "", flex = 0.5f)) + chars("asdfghjkl", "@#\$_&-+()") + Key(Kind.SPACER, "", flex = 0.5f),
                listOf(Key(Kind.SHIFT, "⇧", flex = 1.5f)) + chars("zxcvbnm", "*\"':;!?") + back,
                // the comma as wide as the period (the apostrophe while swiping), from Space
                listOf(Key(Kind.PAGE, "?123", flex = 1.3f, to = if (pad != null) Page.PAD else Page.NUMBERS), Key(Kind.CHAR, ",", flex = 1.25f), Key(Kind.SPACE, " ", flex = 4.7f), Key(Kind.CHAR, ".", flex = 1.25f), enter),
            )
            // a phone-style pad: big digits in three columns, the field's few other characters at the
            // sides, and ABC for anything else
            Page.PAD -> {
                val x = padExtras(pad ?: Pad.NUMBER).map { it.toString() }
                fun d(c: Char) = Key(Kind.CHAR, c.toString(), flex = PAD_DIGIT_FLEX)
                fun e(i: Int, flex: Float = 1f) = Key(Kind.CHAR, x[i], flex = flex)
                val side = PAD_SIDE_FLEX
                listOf(
                    listOf(e(0), d('1'), d('2'), d('3'), Key(Kind.BACK, "⌫", flex = side)),
                    listOf(e(1), d('4'), d('5'), d('6'), Key(Kind.SPACE, " ", flex = side)),
                    listOf(e(2), d('7'), d('8'), d('9'), e(3, side)),
                    listOf(Key(Kind.PAGE, "ABC", flex = 1f, to = Page.LETTERS), e(4, PAD_DIGIT_FLEX), d('0'), e(5, PAD_DIGIT_FLEX), Key(Kind.ENTER, "↵", flex = side)),
                )
            }
            // with the number row up, the digits are in it, and a row of symbols takes their place
            Page.NUMBERS -> (if (numberRow) listOf(chars(NUMBER_ROW), chars(NUMBERS_EXTRA_ROW)) else listOf(chars("1234567890"))) + listOf(
                chars("@#\$_&-+()/"),
                listOf(Key(Kind.PAGE, "=\\<", flex = 1.5f, to = Page.SYMBOLS)) + chars("*\"':;!?") + back,
                listOf(Key(Kind.PAGE, "ABC", flex = 1.3f, to = Page.LETTERS), menu, Key(Kind.CHAR, ","), space, Key(Kind.CHAR, "."), enter),
            )
            // the cursor pad takes the three rows' room (laid out in [layout]); the bottom row stays
            Page.CURSOR -> listOf(emptyList(), emptyList(), emptyList(),
                listOf(Key(Kind.PAGE, "ABC", flex = 1.3f, to = Page.LETTERS), menu, Key(Kind.CHAR, ","), space, Key(Kind.CHAR, "."), enter))
            // the emoji grid takes the three rows' room; its bottom row is ABC, a tab per group, and ⌫
            Page.EMOJI -> listOf(emptyList(), emptyList(), emptyList(),
                listOf(Key(Kind.PAGE, "ABC", flex = 1.3f, to = Page.LETTERS)) +
                    (listOf(RECENT_TAB) + (host.emoji()?.groups?.map { it.id } ?: emptyList())).map { Key(Kind.EMOJI_TAB, it, flex = EMOJI_TAB_FLEX) } +
                    Key(Kind.BACK, "⌫", flex = 1.3f))
            Page.SYMBOLS -> (if (numberRow) listOf(chars(NUMBER_ROW)) else emptyList()) + listOf(
                chars("~`|•√π÷×¶∆"),
                chars("£¢€¥^°={}\\"),
                listOf(Key(Kind.PAGE, "?123", flex = 1.5f, to = Page.NUMBERS)) + chars("%©®™✓[]") + back,
                listOf(Key(Kind.PAGE, "ABC", flex = 1.3f, to = Page.LETTERS), menu, Key(Kind.CHAR, "<"), space, Key(Kind.CHAR, ">"), enter),
            )
        }
        if (!card.isEmpty) layout(card)
    }

    /** The keys' corner radius for the keyboard as laid out ([keyRadiusDp]). */
    private var keyRadius = 0f

    /** Enter's resting corner radius at the current keyboard height. */
    val enterRadius: Float get() = rows.flatten().firstOrNull { it.kind == Kind.ENTER }
        ?.rect?.height()?.times(ENTER_ROUNDNESS) ?: 0f

    /** Lays the keys out in [panel], the open panel's rectangle (in the bar's coordinates). */
    fun layout(panel: RectF) {
        if (card != panel) invalidateTapLayout()
        card.set(panel)
        val side = host.dp(6f)
        val gap = host.dp(KEY_GAP_DP)
        val rowGap = host.dp(ROW_GAP_DP)
        val inner = card.width() - 2 * side
        val kw = if (hand == null) inner else oneHandWidth(inner, host.dp(1f))
        keysLeft = if (hand == Hand.RIGHT) card.right - side - kw else card.left + side
        keysRight = keysLeft + kw
        keyRadius = host.dp(keyRadiusDp(kw / host.dp(1f)))
        // the handle takes touches all the way across; the suggestions stay over the keys
        handle.set(card.left, card.top, card.right, card.top + host.dp(HANDLE_DP))
        voiceButton.set(keysRight - host.dp(48f), handle.bottom, keysRight, handle.bottom + host.dp(stripDp))
        if (cleanShown) {
            val right = voiceButton.left - host.dp(CLEAN_GAP_DP)
            cleanButton.set(right - host.dp(CLEAN_DP), voiceButton.top, right, voiceButton.bottom)
            cleanDead.set(cleanButton.left - host.dp(CLEAN_STRIP_GAP_DP), voiceButton.top, voiceButton.left, voiceButton.bottom)
        } else { cleanButton.setEmpty(); cleanDead.setEmpty() }
        strip.set(keysLeft, handle.bottom, if (cleanShown) cleanDead.left else voiceButton.left, voiceButton.bottom)
        val sw = strip.width() / 3
        for (i in 0..2) slots[i].set(strip.left + i * sw, strip.top, strip.left + (i + 1) * sw, strip.bottom)
        val top = strip.bottom + host.dp(KEYS_TOP_DP)
        val bottom = card.bottom - host.dp(KEYS_BOTTOM_DP)
        // Keep a little more room above the bottom row, so z–m and Space are easier to tell apart.
        // every page with Space under three rows (all but the number pad) gets the same room over it
        val extra = if (page != Page.PAD && rows.size > 1) host.dp(LETTER_ROW_EXTRA_GAP_DP) else 0f
        // voicebar-abm: with the number row on, the panel has its band on top of the usual room. The
        // bottom row is sized from the room without it, so it stays put on every page; on the letters
        // the band is exactly one letter row and its gap, so the letters keep their size.
        val area = bottom - top
        val band = if (numberRow && extra != 0f) area - roomWithoutNumberRow(area, rowGap, extra) else 0f
        val baseRows = if (numberRowShown) rows.size - 1 else rows.size
        val kh = (area - band - (baseRows - 1) * rowGap) / baseRows
        val lastTop = bottom - kh
        // the number row is a little shorter than a letter row ([NUMBER_ROW_HEIGHT]); the letters keep theirs
        val shares = (rows.size - 1) - if (numberRowShown) 1 - NUMBER_ROW_HEIGHT else 0f
        val upperH = if (extra == 0f) kh else (lastTop - rowGap - extra - top - (rows.size - 2) * rowGap) / shares
        fun rowH(r: Int) = if (numberRowShown && r == 0) upperH * NUMBER_ROW_HEIGHT else upperH
        var rowTop = top
        for ((r, row) in rows.withIndex()) {
            val flex = row.sumOf { it.flex.toDouble() }.toFloat()
            val last = r == rows.lastIndex
            val letterBottom = last && page == Page.LETTERS
            // Size against the original row, giving the gap from the removed Menu key to Space.
            val gaps = if (letterBottom) row.size else row.size - 1
            val unit = (kw - gaps * gap) / flex
            var x = keysLeft
            val y = if (extra == 0f) top + r * (kh + rowGap) else if (last) lastTop else rowTop
            val h = if (last) kh else rowH(r)
            if (!last) rowTop += rowH(r) + rowGap
            for (k in row) {
                val width = unit * k.flex + if (letterBottom && k.kind == Kind.SPACE) gap else 0f
                k.rect.set(x, y, x + width, y + h)
                x += width + gap
            }
        }
        // the cursor pad: its chips where the suggestions are, the pad down to the bottom row
        for (r in padChips) r.setEmpty()
        cursorPad.setEmpty()
        if (page == Page.CURSOR) {
            val cg = host.dp(8f)
            val cw = (keysRight - keysLeft - (padChips.size - 1) * cg) / padChips.size
            for ((i, r) in padChips.withIndex()) r.set(keysLeft + i * (cw + cg), strip.top + host.dp(2f), keysLeft + i * (cw + cg) + cw, strip.bottom - host.dp(2f))
            cursorPad.set(keysLeft, top, keysRight, lastTop - rowGap)
        }
        // the emoji grid: from the suggestions' row down to the bottom row
        val gridWas = RectF(emojiGrid)
        emojiGrid.setEmpty()
        emojiSearch.setEmpty()
        if (page == Page.EMOJI) {
            if (host.emoji() != null) emojiSearch.set(keysLeft + host.dp(8f), strip.top + host.dp(4f), keysRight - host.dp(8f), strip.top + host.dp(EMOJI_SEARCH_DP))
            emojiGrid.set(keysLeft, if (emojiSearch.isEmpty) strip.top else emojiSearch.bottom + host.dp(2f), keysRight, lastTop - rowGap)
        }
        if (emojiGrid != gridWas) layoutEmoji()
        // one-handed: its two keys stacked in the room beside the letters, against them (on a wide
        // screen the room is wide, and the far edge is out of reach), level with the middle rows
        for (k in handKeys) k.rect.setEmpty()
        if (hand != null) {
            val room = inner - kw
            val bw = min(room - 2 * gap, host.dp(HAND_KEY_DP))
            val m = min((room - bw) / 2, host.dp(HAND_KEY_GAP_DP))
            val bx = if (hand == Hand.RIGHT) keysLeft - m - bw else keysRight + m
            // the two letter rows over the bottom one (under the number row when it's up)
            val first = rows.size - 3
            for ((i, k) in handKeys.withIndex()) {
                val y = top + (first + i) * (upperH + rowGap)
                k.rect.set(bx, y, bx + bw, y + upperH)
            }
        }
    }

    /** Where a touch at [x] falls on the suggestions: they reach the screen's edge, but not into the one-handed room. */
    private fun stripX(x: Float) = if (inRoom(x)) x else x.coerceIn(strip.left, strip.right - 0.5f)

    /** One-handed, whether x is in the room beside the keys (past half the gap from their edge). */
    private fun inRoom(x: Float): Boolean {
        val half = host.dp(KEY_GAP_DP) / 2
        return when (hand) {
            Hand.RIGHT -> x < keysLeft - half
            Hand.LEFT -> x > keysRight + half
            null -> false
        }
    }

    // ---------------------------------------------------------------- touch

    /** One finger on the keyboard. */
    /**
     * voicebar-h1rk: the sparkling wash under a finger on a key. Off unless asked for
     * ([Prefs.TOUCH_TEXTURE_KEYS]): a key's press is otherwise drawn once, whole, with no frames after it.
     */
    private val letGo = HashMap<Key, Long>()
    private var wasPressed: Set<Key> = emptySet()
    val texture = TouchTexture { host.invalidate() }.apply { enabled = false }
    private inner class Touch(val id: Int, var key: Key?, val x0: Float, val y0: Float) {
        /** Its key's texture has been started. */
        var sparked = false
        /** Its key went in already (a second thumb came down, or ⌫ acts on the way down). */
        var done = false
        /** A rolling thumb can finish Space before its finger actually lifts. */
        var spaceFinished = false
        var sliding = false
        var slideX = 0f
        /** When the finger came down: a quick flick right on Space puts in the next word. */
        var downAt = 0L
        var onHandle = false
        /** On the cleanup key. */
        var onClean = false
        /** The handle held still: it's the resize grip, and the height it started from and where. */
        var resizing = false
        var h0 = 0f
        var ry0 = 0f
        /**
         * Where the finger is now on the screen, for the grip. Not in the view's coordinates: the grip
         * resizes the keyboard's window, which moves the view under a finger that's holding still.
         */
        var yNow = y0
        /** The handle's last point and how fast it was moving down (px per ms), for a flick. */
        var lastY = y0
        var lastAt = android.os.SystemClock.uptimeMillis()
        var speed = 0f
        var onVoice = false
        var slot = -1
        /** The login strip being slid sideways: it doesn't tap, and where it started. */
        var stripDragged = false
        var scroll0 = 0f
        var useCapturedChoice = false
        var stripChoice: StripChoice? = null
        /** On a suggestion with a word in it, and still over its cell: the cell shows the press. */
        var slotLit = false
        /** Held: the choices above the key, which one's under the finger. */
        var choices: List<String>? = null
        val choiceRects = mutableListOf<RectF>()
        var hot = -1
        var defaultHot = -1
        val hold = Runnable { held(this) }
        /** Where the finger has been, in the bar's coordinates and at what time, for a swipe. */
        val path = mutableListOf(Triple(x0, y0, android.os.SystemClock.uptimeMillis()))
        /** The finger slid off its letter: a swipe, typed as a whole word when it lifts. */
        var swiping = false
        /** The swipe dipped down to the comma, the apostrophe while swiping. */
        var apostrophe = false
        /** On the cursor pad (or space held into it), and on which of its chips. */
        var onPad = false
        var chip = -1
        /** On the emoji grid: the emoji it came down on, and whether it's scrolling the grid instead. */
        var onEmoji = false
        var emojiCell: EmojiCell? = null
        var emojiScrolling = false
        /** Where the finger is now (the cursor pad's other fingers take over from here). */
        var nowX = x0
        var nowY = y0
        /** Physical key and layout when the contact began, even when predictions choose another key. */
        var base: Key? = null
        var grid: KeyGrid? = null
        var rollX = Float.NaN
        var rollY = Float.NaN
        var overlapped = false
        var cadence = TapEvidence.Cadence.UNKNOWN
        /**
         * Came down on a page key (?123, ABC, =\<): the page changed at once, and this is the page
         * it came from. Sliding onto a key there can type it when the finger lifts.
         */
        var pageFrom: Page? = null
        /** On a page key: it slid off the key it came down on. */
        var slid = false
        val repeat = object : Runnable {
            override fun run() { back(true); host.post(this, REPEAT_MS) }
        }
    }

    private val touches = LinkedHashMap<Int, Touch>()
    private var previousOrdinaryDown: Long? = null
    val touchActive get() = touches.isNotEmpty()
    private var lastShiftTap = Long.MIN_VALUE / 2

    /**
     * Whether ([x], [y]) is the keyboard's (so its touches are ours): anywhere across the panel's
     * height, out to the screen's edges, as Gboard's keys are. The card is drawn a little in from
     * the edges, but a thumb at the very edge still means the key at that end of the row.
     */
    fun contains(x: Float, y: Float) = !card.isEmpty && y >= card.top && y < card.bottom

    /** Low taps on the bottom letters get the gap and a small strip at Space's upper edge.
     * This is geometric, independent of word predictions; Space's center stays unchanged.
     * The letters' reach is measured from their own bottom edge (a row gap and the guard below
     * it), so the letters page's extra room under them goes to Space's visible key, not to them.
     */
    private fun letterAboveSpace(x: Float, y: Float): Key? {
        if (page != Page.LETTERS && page != Page.NUMBERS && page != Page.SYMBOLS) return null
        val space = rows.lastOrNull()?.firstOrNull { it.kind == Kind.SPACE } ?: return null
        val guard = min(host.dp(SPACE_TOP_GUARD_DP), space.rect.height() * 0.15f)
        val letterBottom = rows.getOrNull(rows.size - 2)?.firstOrNull { it.aboveSpace() }?.rect?.bottom ?: return null
        val reach = min(space.rect.top + guard, letterBottom + host.dp(ROW_GAP_DP) + guard)
        if (x < space.rect.left || x >= space.rect.right || y >= reach) return null
        var nearest: Key? = null
        var distance = Float.POSITIVE_INFINITY
        for (key in rows.getOrNull(rows.size - 2) ?: return null) if (key.aboveSpace()) {
            val d = abs(key.rect.centerX() - x)
            if (d < distance) { nearest = key; distance = d }
        }
        nearest ?: return null
        if (y < nearest.rect.bottom || x < nearest.rect.left - host.dp(KEY_GAP_DP) / 2 ||
            x > nearest.rect.right + host.dp(KEY_GAP_DP) / 2) return null
        return nearest
    }

    private fun keyAt(x: Float, y: Float): Key? {
        // one-handed, the room beside the keys has only its own two: a tap anywhere else there is nothing
        if (inRoom(x)) return handKeys.firstOrNull { RectF(it.rect).apply { inset(-host.dp(6f), -host.dp(ROW_GAP_DP) / 2) }.contains(x, y) }
        letterAboveSpace(x, y)?.let { return it }
        val all = rows.flatten().filter { it.kind != Kind.SPACER }
        // inside a key, else the nearest one (the gaps between keys still type)
        all.firstOrNull { it.rect.contains(x, y) }?.let { return letterOverEdge(it, x, y) ?: it }
        if (y < (rows.firstOrNull { it.isNotEmpty() }?.firstOrNull()?.rect?.top ?: 0f) - host.dp(4f)) return null
        // beside a row (its end spacer, the card's margin, out to the screen's edge): that row's end key
        val ends = HashSet<Key>()
        for (row in rows) row.filter { it.kind != Kind.SPACER }.let { r -> r.firstOrNull()?.let { if (x < it.rect.left) ends += it }; r.lastOrNull()?.let { if (x > it.rect.right) ends += it } }
        fun dist(k: Key) = if (k in ends) d2(RectF(Float.NEGATIVE_INFINITY, k.rect.top, Float.POSITIVE_INFINITY, k.rect.bottom), x, y) else d2(k.rect, x, y)
        return all.minByOrNull { dist(it) }?.takeIf { dist(it) < host.dp(14f) * host.dp(14f) }
    }

    /**
     * A tap on ⇧ or ⌫ at the edge they share with a letter is the letter's: their top band, under
     * a and l, and their inner side, beside z and m. Thumbs reaching for those letters land low or
     * wide far more often than anyone means the function key from its very edge, and a stray ⇧ or
     * ⌫ costs more to undo than a stray letter. The keys keep their middles.
     */
    private fun letterOverEdge(k: Key, x: Float, y: Float): Key? {
        if (page != Page.LETTERS || (k.kind != Kind.SHIFT && k.kind != Kind.BACK)) return null
        val r = k.rect
        val row = rows.indexOfFirst { k in it }
        if (y < r.top + r.height() * FN_EDGE_TOP) {
            val half = host.dp(KEY_GAP_DP) / 2
            rows.getOrNull(row - 1)?.firstOrNull { it.isLetter() && x >= it.rect.left - half && x < it.rect.right + half }?.let { return it }
        }
        val inner = r.width() * FN_EDGE_SIDE
        val letters = rows.getOrNull(row)?.filter { it.isLetter() } ?: return null
        return when (k.kind) {
            Kind.SHIFT -> letters.firstOrNull()?.takeIf { x > r.right - inner }
            else -> letters.lastOrNull()?.takeIf { x < r.left + inner }
        }
    }

    private fun Key.isLetter() = kind == Kind.CHAR && label.length == 1 && label[0] in 'a'..'z'
    /** A character in the row over Space: a letter, or on the symbol pages its symbol. */
    private fun Key.aboveSpace() = if (page == Page.LETTERS) isLetter() else kind == Kind.CHAR

    /**
     * The key a tap at ([x], [y]) types. Under a letter's middle, always that letter, so names and
     * rare words still type as aimed. Out toward its edge, the letter there and the ones beside it
     * are weighed: how near the tap is to each one's middle, and how likely each is to come next
     * ([letterOdds]). In effect the likely next letters' targets grow, unseen, into their
     * neighbors' edges, and the unlikely ones' shrink (as iOS and Gboard do).
     */
    private fun tapKey(x: Float, y: Float, physical: Key?): Key? {
        if (!inRoom(x)) spaceBorder(x, y)?.let { return it }
        val base = physical ?: return null
        // A rescued low tap belongs to the physical letter above, not a prediction next to it.
        if (base.isLetter() && y >= base.rect.bottom) return base
        val odds = letterOdds
        if (odds == null || odds.size != 26 || page != Page.LETTERS || !base.isLetter()) return base
        val r = base.rect
        if (abs(x - r.centerX()) < r.width() * TAP_CORE && abs(y - r.centerY()) < r.height() * TAP_CORE) return base
        val reach = r.width() * TAP_REACH_KEYS
        var best = base
        var bestScore = Float.NEGATIVE_INFINITY
        for (k in rows.flatten()) {
            if (!k.isLetter() || (k !== base && d2(k.rect, x, y) > reach * reach)) continue
            val dx = (x - k.rect.centerX()) / (k.rect.width() * TAP_SIGMA) - T.tapAimX.v / TAP_SIGMA
            val dy = (y - k.rect.centerY()) / (k.rect.height() * TAP_SIGMA) - T.tapAimY.v / TAP_SIGMA
            // a little of every letter, so none is ever ruled out
            val p = odds[k.label[0] - 'a'] * (1f - TAP_FLOOR) + TAP_FLOOR / 26f
            val score = -0.5f * (dx * dx + dy * dy) + TAP_LANGUAGE * kotlin.math.ln(p)
            if (score > bestScore) { bestScore = score; best = k }
        }
        return best
    }

    /**
     * At the border between space and the letters above it, both are weighed: how near the tap is to
     * each one's middle, and how likely the word is to end here ([spaceOdds]) against going on with
     * each letter ([letterOdds]). Mid-word ("ignor") the letters' targets reach down into space's
     * top edge; after a finished word ("the") space's reaches up into theirs. Space keeps the middle
     * of its height and each letter its middle, as ever. Null outside the border, or with no odds
     * (then [letterAboveSpace] decides by place).
     */
    private fun spaceBorder(x: Float, y: Float): Key? {
        val end = spaceOdds ?: return null
        val odds = letterOdds
        if (page != Page.LETTERS || odds == null || odds.size != 26) return null
        val space = rows.lastOrNull()?.firstOrNull { it.kind == Kind.SPACE } ?: return null
        val sr = space.rect
        if (x < sr.left || x >= sr.right) return null
        val letters = rows.getOrNull(rows.size - 2)?.filter { it.isLetter() }?.takeIf { it.isNotEmpty() } ?: return null
        val lr = letters[0].rect
        if (y <= lr.centerY() + lr.height() * TAP_CORE || y >= sr.centerY() - sr.height() * SPACE_CORE) return null
        val reach = lr.width() * TAP_REACH_KEYS
        fun language(p: Float) = TAP_LANGUAGE * kotlin.math.ln(p * (1f - TAP_FLOOR) + TAP_FLOOR / 27f)
        val sdy = (y - sr.centerY()) / (sr.height() * TAP_SIGMA)
        var best = space
        var bestScore = -0.5f * sdy * sdy + language(end)
        for (k in letters) {
            if (x < k.rect.left - reach || x > k.rect.right + reach) continue
            val dx = (x - k.rect.centerX()) / (k.rect.width() * TAP_SIGMA)
            val dy = (y - k.rect.centerY()) / (k.rect.height() * TAP_SIGMA)
            val score = -0.5f * (dx * dx + dy * dy) + language((1f - end) * odds[k.label[0] - 'a'])
            if (score > bestScore) { bestScore = score; best = k }
        }
        return best
    }

    private fun d2(r: RectF, x: Float, y: Float): Float {
        val dx = max(0f, max(r.left - x, x - r.right))
        val dy = max(0f, max(r.top - y, y - r.bottom))
        return dx * dx + dy * dy
    }

    /** [screenY]: the finger's height on the screen (the grip's measure); the view's [y] when it's the same. */
    fun down(id: Int, x: Float, y: Float, screenY: Float = y, time: Long = android.os.SystemClock.uptimeMillis()) {
        // the handle being pulled has the panel to itself
        if (touches.values.any { it.onHandle }) return
        // rolling thumbs: the first key goes in now, as the next comes down
        var overlaps = false
        for (t in touches.values) if (!t.done && !t.swiping && !t.sliding && t.choices == null && t.pageFrom == null &&
            (t.key?.kind == Kind.CHAR || t.key?.kind == Kind.SPACE)) {
            host.cancel(t.hold)
            t.done = true
            t.overlapped = true
            overlaps = true
            commit(t.key!!, t)
            finishSpace(t)
        }
        val t = Touch(id, null, x, y)
        t.downAt = time
        t.yNow = screenY
        t.overlapped = overlaps
        touches[id] = t
        // the handle and the suggestions reach the screen's edges too
        val cx = x.coerceIn(card.left, card.right - 0.5f)
        when {
            handle.contains(cx, y) -> {
                t.onHandle = true
                host.cancel(settle)
                // a light tick: the handle's in hand
                host.haptic(if (android.os.Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.GESTURE_START else HapticFeedbackConstants.CLOCK_TICK)
                // held still, it turns into the grip
                host.post(t.hold, HANDLE_HOLD_MS)
            }
            page == Page.CURSOR && padChips.any { it.contains(x, y) } -> {
                t.chip = padChips.indexOfFirst { it.contains(x, y) }
                if (chipEnabled(t.chip)) host.haptic(HapticFeedbackConstants.KEYBOARD_TAP)
            }
            page == Page.CURSOR && cursorPad.contains(x, y) -> padDown(t, x, y, arrows = true)
            page == Page.CURSOR && y < cursorPad.top -> Unit
            page == Page.EMOJI && emojiSearch.contains(x, y) -> {
                t.done = true
                host.haptic(HapticFeedbackConstants.KEYBOARD_TAP)
                startEmojiSearch()
            }
            searching && strip.contains(stripX(x), y) && stripX(x) < slots[2].right -> {
                t.done = true
                searchTap(stripX(x))
            }
            page == Page.EMOJI && emojiGrid.contains(x, y) -> {
                host.cancel(emojiFling)
                t.onEmoji = true
                t.lastY = y; t.lastAt = time; t.speed = 0f
                t.emojiCell = emojiCellAt(x, y)
                if (t.emojiCell != null) host.haptic(HapticFeedbackConstants.KEYBOARD_TAP)
                if (t.emojiCell?.emoji?.tones == true) host.post(t.hold, HOLD_MS)
            }
            page == Page.EMOJI && y < emojiGrid.top -> Unit
            cleanShown && cleanButton.contains(x, y) -> {
                t.onClean = true
                if (clean == Clean.READY) host.haptic(HapticFeedbackConstants.KEYBOARD_TAP)
            }
            // the room around it does nothing, so a near miss isn't a cleanup or a dictation
            cleanShown && cleanDead.contains(x, y) -> t.done = true
            voiceButton.contains(x.coerceIn(keysLeft, keysRight - 0.5f), y) && !inRoom(x) -> {
                t.onVoice = true
                host.haptic(HapticFeedbackConstants.KEYBOARD_TAP)
            }
            strip.contains(stripX(x), y) -> {
                val stripX = stripX(x)
                t.slot = if (offer != null) {
                    if (stripX < strip.left + host.dp(OFFER_NO_DP)) OFFER_NO else OFFER_YES
                } else if (quickStrip || labeledStrip) stripChoices.indices.firstOrNull { quickCell(it).contains(stripX, y) } ?: -1
                else slots.indexOfFirst { it.contains(stripX, y) }
                t.scroll0 = stripScroll
                if (t.slot >= 0 && structuredSuggestions) {
                    t.useCapturedChoice = true
                    t.stripChoice = when {
                        wideChoice -> stripChoices[0]
                        labeledStrip -> stripChoices.getOrNull(t.slot)
                        quickStrip -> stripChoices.getOrNull(t.slot)?.takeIf { c -> c.quickKey?.let(host::quickEnabled) == true }
                        else -> stripChoices.getOrNull(slotWord(t.slot))
                    }
                }
                // a word's whole cell lights while it's held there (an empty one doesn't)
                t.slotLit = offer == null && t.slot >= 0 &&
                    (if (t.useCapturedChoice) t.stripChoice != null else suggestions.getOrNull(slotWord(t.slot)) != null)
            }
            else -> {
                val base = keyAt(x, y)
                val k = tapKey(x, y, base) ?: return
                host.haptic(HapticFeedbackConstants.KEYBOARD_TAP)
                // a page key turns the page as it's touched, so the finger can slide to a key on it
                if (k.kind == Kind.PAGE) {
                    t.pageFrom = page
                    page = k.to ?: Page.LETTERS
                    build()
                    t.key = keyAt(x, y)
                    host.invalidate()
                    return
                }
                t.key = k
                if (page == Page.LETTERS && (k.isLetter() || k.kind == Kind.SPACE)) {
                    t.base = base
                    t.grid = letterGrid()
                    t.cadence = TapEvidence.Cadence.of(previousOrdinaryDown?.let { time - it })
                    previousOrdinaryDown = time
                } else previousOrdinaryDown = null
                when (k.kind) {
                    Kind.CHAR -> if (choicesFor(k).isNotEmpty()) host.post(t.hold, HOLD_MS)
                    Kind.BACK -> { back(false); t.done = true; host.post(t.repeat, REPEAT_START_MS) }
                    Kind.SPACE -> {
                        t.useCapturedChoice = structuredSuggestions
                        // (an empty field's shortcuts aren't a word a flick puts in)
                        t.stripChoice = stripChoices.firstOrNull().takeIf { offer == null && it?.shortcut != true }
                        host.spacePressed()
                        // held still: the cursor pad
                        if (page != Page.PAD) host.post(t.hold, SPACE_HOLD_MS)
                    }
                    Kind.MENU -> host.post(t.hold, HOLD_MS)
                    else -> Unit
                }
            }
        }
        host.invalidate()
    }

    fun move(id: Int, x: Float, y: Float, time: Long = android.os.SystemClock.uptimeMillis(), screenY: Float = y) {
        val t = touches[id] ?: return
        t.nowX = x; t.nowY = y
        if (t.onPad) { if (id == padTouch) padMove(x, y); return }
        if (t.onEmoji) { emojiMove(t, x, y, time); return }
        if (t.chip >= 0) return
        if (t.resizing) { resizeTo(t, screenY, done = false); return }
        if (t.onHandle) {
            // moved before the hold: a pull, as ever
            t.yNow = screenY
            if (abs(y - t.y0) > host.dp(HANDLE_SLOP_DP)) host.cancel(t.hold)
            pullTo(t, y, time)
            return
        }
        if (t.pageFrom != null) {
            val now = keyAt(x, y)
            if (now !== t.key) {
                t.key = now
                t.slid = true
                if (now != null) host.haptic(HapticFeedbackConstants.CLOCK_TICK)
                host.invalidate()
            }
            return
        }
        if (t.slot >= 0 && labeledStrip && (t.stripDragged || abs(x - t.x0) > host.dp(8f))) {
            t.stripDragged = true
            if (t.slotLit) t.slotLit = false
            stripScroll = (t.scroll0 - (x - t.x0)).coerceIn(0f, labeledWidths().second)
            host.invalidate()
            return
        }
        if (t.slot >= 0) {
            // slid off its cell, the press lets go (lifting there takes nothing); back on, it's held again
            val lit = offer == null && slotRect(t.slot).contains(stripX(x), y) &&
                (if (t.useCapturedChoice) t.stripChoice != null else suggestions.getOrNull(slotWord(t.slot)) != null)
            if (lit != t.slotLit) { t.slotLit = lit; host.invalidate() }
            return
        }
        val k = t.key ?: return
        if (k.kind == Kind.CHAR) t.path += Triple(x, y, time)
        // a letter's finger sliding past its neighbor (rolling onto the next key is still a tap on it),
        // alone on the letters: a swipe
        if (!t.swiping && swipeEnabled && k.kind == Kind.CHAR && page == Page.LETTERS && !t.done && t.choices == null && touches.size == 1 &&
            k.label[0] in 'a'..'z' && kotlin.math.hypot(x - t.x0, y - t.y0) > k.rect.width() * SWIPE_START_KEYS) {
            t.swiping = true
            host.cancel(t.hold)
            host.invalidate()
        }
        if (t.swiping) {
            // down to the comma: the apostrophe, lit (and a tick) the first time the finger gets there
            if (!t.apostrophe && inApostrophe(x, y)) { t.apostrophe = true; host.haptic(HapticFeedbackConstants.CLOCK_TICK) }
            host.invalidate()
            return
        }
        t.choices?.let {
            val hot = if (isLetterComma(t.key)) dpadHot(t, x, y) else if (abs(x - t.x0) < host.dp(8f)) t.defaultHot else t.choiceRects.indexOfFirst { r -> x >= r.left && x < r.right }
                .let { i -> if (i >= 0) i else if (x < t.choiceRects.first().left) 0 else t.choiceRects.lastIndex }
            if (hot != t.hot) { t.hot = hot; host.haptic(HapticFeedbackConstants.CLOCK_TICK); host.invalidate() }
            return
        }
        if (k.kind == Kind.SPACE) {
            if (t.done) return
            // a quick flick right is the next word (lifting decides); held, slow, leftward, or with no
            // word to put in, a slide moves the cursor, from where the finger came down
            val mayFlick = x > t.x0 && time - t.downAt < FLICK_MS && flickWord(t) != null
            // moving isn't holding still: no cursor pad
            if (abs(x - t.x0) > host.dp(SLIDE_START_DP) || abs(y - t.y0) > host.dp(SLIDE_START_DP)) host.cancel(t.hold)
            if (!t.sliding && abs(x - t.x0) > host.dp(SLIDE_START_DP) && !mayFlick) { t.sliding = true; t.slideX = t.x0 }
            if (t.sliding) {
                val step = host.dp(SLIDE_STEP_DP)
                while (x - t.slideX >= step) { t.slideX += step; host.key(Bar.Key.RIGHT, true) }
                while (t.slideX - x >= step) { t.slideX -= step; host.key(Bar.Key.LEFT, true) }
            }
            return
        }
        // a letter slid well onto its neighbor: that one goes in instead. Only well onto it: a finger
        // rolls a little as it lifts, and a tap near an edge shouldn't turn into the key beside it
        if (k.kind == Kind.CHAR && !t.done && kotlin.math.hypot(x - t.x0, y - t.y0) > k.rect.width() * ROLL_KEYS) {
            val now = keyAt(x, y)
            if (now != null && now !== k && now.kind == Kind.CHAR) {
                host.cancel(t.hold)
                t.key = now
                t.rollX = x
                t.rollY = y
                if (choicesFor(now).isNotEmpty()) host.post(t.hold, HOLD_MS)
                host.invalidate()
            }
        }
    }

    fun up(id: Int, x: Float, y: Float, time: Long = android.os.SystemClock.uptimeMillis(), screenY: Float = y) {
        val t = touches.remove(id) ?: return
        host.cancel(t.hold)
        host.cancel(t.repeat)
        when {
            t.onPad -> padUp(t)
            t.onEmoji -> emojiUp(t, x, y)
            t.chip >= 0 -> if (padChips[t.chip].contains(x, y)) chipTap(t.chip)
            t.onClean -> if (clean == Clean.READY && cleanButton.contains(x, y)) host.cleanup()
            t.onVoice -> if (!inRoom(x) && voiceButton.contains(x.coerceIn(keysLeft, keysRight - 0.5f), y)) host.voice()
            t.swiping -> { t.path += Triple(x, y, time); sendSwipe(t) }
            t.resizing -> resizeTo(t, screenY, done = true)
            t.onHandle -> {
                pull = max(0f, y - t.y0)
                val flicked = pull > host.dp(PULL_FLICK_MIN_DP) && t.speed > host.dp(PULL_FLICK_DP_PER_MS)
                if (pull > host.dp(PULL_CLOSE_DP) || flicked) host.close() else host.post(settle, 16L)
            }
            t.slot == OFFER_YES || t.slot == OFFER_NO -> if (strip.contains(stripX(x), y)) host.offer(t.slot == OFFER_YES)
            t.slot >= 0 -> if (offer == null && !t.stripDragged && slotRect(t.slot).contains(stripX(x), y)) {
                // one tap of feel, only when a word actually goes in (not for an empty cell)
                if (t.useCapturedChoice) t.stripChoice?.let { host.haptic(HapticFeedbackConstants.KEYBOARD_TAP); host.suggest(it) }
                else suggestions.getOrNull(slotWord(t.slot))?.let { host.haptic(HapticFeedbackConstants.KEYBOARD_TAP); host.suggest(it) }
            }
            t.choices != null -> t.choices?.getOrNull(t.hot)?.let { commitHeldChoice(t, it) }
            t.pageFrom != null -> pageSlid(t, x, y)
            t.done || t.sliding -> Unit
            t.key?.kind == Kind.SPACE && isFlick(t, x, y, time) -> flickWord(t)?.let {
                host.haptic(HapticFeedbackConstants.CLOCK_TICK)
                val choice = t.stripChoice
                if (choice == null) host.suggest(it) else host.suggest(choice)
            }
            else -> t.key?.let { commit(it, t) }
        }
        finishSpace(t)
        if (cleanLayoutPending && touches.isEmpty()) relayoutForClean()
        host.invalidate()
    }

    /** The word a flick right on Space puts in: the strip's middle one (none while it's asking something). */
    private fun flickWord(t: Touch): String? = when {
        offer != null -> null
        searching -> null
        t.useCapturedChoice -> t.stripChoice?.takeUnless { it.shortcut }?.text
        structuredSuggestions && stripChoices.firstOrNull()?.shortcut == true -> null
        else -> suggestions.firstOrNull()
    }

    /** Lifted after a quick, mostly sideways move right on Space. */
    private fun isFlick(t: Touch, x: Float, y: Float, time: Long): Boolean {
        val dx = x - t.x0
        return dx > host.dp(FLICK_DP) && abs(y - t.y0) < dx && time - t.downAt < FLICK_MS
    }

    private fun finishSpace(t: Touch) {
        if (t.key?.kind == Kind.SPACE && !t.spaceFinished) {
            t.spaceFinished = true
            host.spaceReleased()
        }
    }

    fun cancel() {
        // a resize cut short keeps the height it got to
        if (resizing) host.resizeTo(lastShownHeight, true)
        for (t in touches.values) { host.cancel(t.hold); host.cancel(t.repeat) }
        for (t in touches.values) finishSpace(t)
        touches.clear()
        if (cleanLayoutPending) relayoutForClean()
        if (padFingers.isNotEmpty()) { host.cancel(padHold); padFingers.clear(); padTouch = -1; padArrow = null; padSelecting = false; host.stickEnd() }
        previousOrdinaryDown = null
        host.cancel(settle)
        pull = 0f
        host.invalidate()
    }

    /** A slide onto a character or Space on the new page types that key. */
    private fun pageSlid(t: Touch, x: Float, y: Float) {
        val from = t.pageFrom ?: return
        if (!t.slid) return
        val k = keyAt(x, y) ?: return
        if (k.kind != Kind.CHAR && k.kind != Kind.SPACE) return
        commit(k)
        // a slide types one key and goes back: to the letters for a symbol, to where it began for a digit
        val nonDigit = k.kind == Kind.CHAR && k.label.any { !it.isDigit() }
        val destination = if (nonDigit && from != Page.PAD) Page.LETTERS else from
        if (destination != page) {
            page = destination
            build()
        }
    }

    /** True while the handle is the resize grip. */
    val resizing get() = touches.values.any { it.resizing }

    /** The handle held still: a firm tick, the panel back where it sits, and it's the grip. */
    private fun startResize(t: Touch) {
        t.resizing = true
        t.h0 = host.keysHeight()
        t.ry0 = t.yNow
        pull = 0f
        lastShownHeight = t.h0
        host.haptic(HapticFeedbackConstants.LONG_PRESS)
        host.invalidate()
    }

    /** The grip at [screenY]: up is taller; a small catch, with a tick, at the default height. */
    private fun resizeTo(t: Touch, screenY: Float, done: Boolean) {
        // with the number row on, the panel grows faster than the height it's set by: keep it under the finger
        val dy = (t.ry0 - screenY) / host.dp(1f) / (if (numberRow) NUMBER_ROW_GROWTH else 1f)
        val h = gripHeight(t.h0, dy, host.heightRange())
        if (h != lastShownHeight && (h == DEFAULT_HEIGHT_DP || h == host.heightRange().start || h == host.heightRange().endInclusive))
            host.haptic(HapticFeedbackConstants.CLOCK_TICK)
        lastShownHeight = h
        host.resizeTo(h, done)
        host.invalidate()
    }

    /** The height the grip shows: the last one it set (the keyboard's, outside a resize). */
    private var lastShownHeight = DEFAULT_HEIGHT_DP

    /** The handle pulled to [y]: the panel follows the finger down (not up past where it sits). */
    private fun pullTo(t: Touch, y: Float, time: Long) {
        if (time > t.lastAt) { t.speed = (y - t.lastY) / (time - t.lastAt); t.lastY = y; t.lastAt = time }
        pull = max(0f, y - t.y0)
        host.invalidate()
    }

    private fun invalidateTapLayout() {
        if (cachedLetterGrid != null) {
            cachedLetterGrid = null
            previousOrdinaryDown = null
            host.tapLayoutChanged()
        }
    }

    /** Where a to z are (their keys' middles) and a letter key's size, in the bar's coordinates. */
    private fun letterGrid(): com.ryderdavid.voicebar.voice.KeyGrid? {
        cachedLetterGrid?.let { return it }
        val letters = rows.flatten().filter { it.isLetter() }
        if (letters.size != 26) return null
        val c = FloatArray(52)
        for (k in letters) { val i = k.label[0] - 'a'; c[2 * i] = k.rect.centerX(); c[2 * i + 1] = k.rect.centerY() }
        return com.ryderdavid.voicebar.voice.KeyGrid(c, letters[0].rect.width(), letters[0].rect.height()).also { cachedLetterGrid = it }
    }

    /** The letter rows' frame (the swipe models' [0, 1] square), and a swipe sent in it. */
    private fun sendSwipe(t: Touch) {
        if (searching) return // the swipe models write words into the field, not a search
        val letters = rows.dropLast(1).flatten().filter { it.isLetter() }
        if (letters.size != 26) return
        val l = letters.minOf { it.rect.left }; val r = letters.maxOf { it.rect.right }
        val top = letters.minOf { it.rect.top }; val bottom = letters.maxOf { it.rect.bottom }
        val w = max(1f, r - l); val h = max(1f, bottom - top)
        val keys = FloatArray(52)
        for (k in letters) { val i = k.label[0] - 'a'; keys[2 * i] = (k.rect.centerX() - l) / w; keys[2 * i + 1] = (k.rect.centerY() - top) / h }
        // a dip to the comma: an apostrophe, and the trip down there and back isn't part of the word's shape
        val raw = t.path.map { (x, y, ms) -> com.ryderdavid.voicebar.swipe.SwipeDecoder.Point(x, y, ms) }
        val inApos = raw.map { inApostrophe(it.x, it.y) }
        val apostrophe = t.apostrophe || inApos.any { it }
        val path = if (!inApos.any { it }) raw
            else com.ryderdavid.voicebar.swipe.SwipeDecoder.cutDetours(raw, inApos, letters[0].rect.width() * DETOUR_TOLERANCE_KEYS)
        val pts = path.map { com.ryderdavid.voicebar.swipe.SwipeDecoder.Point((it.x - l) / w, (it.y - top) / h, it.t) }
        val caps = when { shift == Shift.LOCK -> 2; upper -> 1; else -> 0 }
        if (shift == Shift.ONCE) shift = Shift.OFF
        host.swipe(pts, keys, caps, apostrophe)
    }

    /** The comma on the letters: the apostrophe while swiping. */
    private fun apostropheKey(): Key? = if (page != Page.LETTERS) null
        else rows.lastOrNull()?.firstOrNull { it.kind == Kind.CHAR && it.label == "," }

    /**
     * Whether a swiping finger at ([x], [y]) is on the apostrophe: in the comma key (and half the gap
     * either side of it), down to the panel's bottom, but not just its top edge (a swipe
     * overshooting x or c).
     */
    private fun inApostrophe(x: Float, y: Float): Boolean {
        val r = apostropheKey()?.rect ?: return false
        val half = host.dp(KEY_GAP_DP) / 2
        return x >= r.left - half && x < r.right + half && y >= r.top + r.height() * APOSTROPHE_TOP_EDGE
    }

    // ---------------------------------------------------------------- the emoji panel (comma held)

    /** One emoji in the grid: what a tap types (its remembered tone on), the emoji, and where (in the grid's scrolled content). */
    class EmojiCell(val text: String, val emoji: EmojiSet.Emoji?, val rect: RectF)
    /** A group's heading in the grid, and where it starts. */
    private class EmojiSection(val id: String, val top: Float)

    private var emojiCells: List<EmojiCell> = emptyList()
    private var emojiSections: List<EmojiSection> = emptyList()
    private var emojiContent = 0f
    /** The recents as the panel opened (they're not reshuffled under the finger while it's open). */
    private var emojiRecents: List<String> = emptyList()
    /** How far down the grid is scrolled. */
    private var emojiScroll = 0f
    /** A flick's speed (px per ms, positive scrolling down the list), easing off. */
    private var flingSpeed = 0f
    private val emojiFling = object : Runnable {
        override fun run() {
            emojiScroll = clampScroll(emojiScroll + flingSpeed * 16f)
            flingSpeed *= FLING_EASE
            if (abs(flingSpeed) > host.dp(FLING_STOP_DP_PER_MS) && emojiScroll > 0f && emojiScroll < maxScroll()) host.post(this, 16L)
            host.invalidate()
        }
    }

    private fun maxScroll() = max(0f, emojiContent - emojiGrid.height())
    private fun clampScroll(v: Float) = v.coerceIn(0f, maxScroll())

    private fun showEmojiPanel() {
        emojiQuery = null
        page = Page.EMOJI
        emojiScroll = 0f
        emojiRecents = host.emojiMemory()?.recent().orEmpty()
        build()
        layoutEmoji()
        host.invalidate()
    }

    // ---------------------------------------------------------------- emoji search

    /** The search bar tapped: the letters back, typing into the search; the strip shows what matches. */
    private fun startEmojiSearch() {
        emojiQuery = ""
        page = Page.LETTERS
        shift = Shift.OFF
        build()
        host.invalidate()
    }

    /** ✕ or Enter: back to the panel. */
    private fun endEmojiSearch() {
        showEmojiPanel()
    }

    /**
     * What the search finds: each word of it starting one of an emoji's words, the ones you've used
     * lately first ("heart": your ❤️ before 😍), in its remembered tone; recents before anything's typed.
     */
    private fun searchResults(): List<String> {
        val q = emojiQuery?.trim() ?: return emptyList()
        val set = host.emoji() ?: return emptyList()
        val memory = host.emojiMemory()
        val recent = emojiRecents.ifEmpty { memory?.recent().orEmpty() }
        if (q.isEmpty()) return recent
        val used = recent.map { EmojiTones.base(it) }
        return set.search(q, EMOJI_SEARCH_RESULTS).sortedBy { e -> used.indexOf(e.text).let { if (it < 0) Int.MAX_VALUE else it } }
            .map { e -> if (e.tones) EmojiTones.apply(e.text, memory?.tone(e.text) ?: 0) else e.text }
    }

    /** The strip while searching: the search (with ✕ at its end), then the emoji it finds, across the suggestions' room. */
    private fun searchLayout(): Triple<RectF, RectF, List<Pair<RectF, String>>> {
        val room = RectF(slots[0].left, strip.top, slots[2].right, strip.bottom)
        val inset = host.dp(5f)
        val pill = RectF(room.left + inset, room.top + inset, room.left + min(host.dp(EMOJI_SEARCH_PILL_DP), room.width() * 0.5f), room.bottom - inset)
        val close = RectF(pill.right - pill.height(), pill.top, pill.right, pill.bottom)
        val cw = host.dp(EMOJI_SEARCH_CELL_DP)
        val cells = ArrayList<Pair<RectF, String>>()
        var x = pill.right + host.dp(4f)
        for (e in searchResults()) {
            if (x + cw > room.right) break
            cells += RectF(x, room.top, x + cw, room.bottom) to e
            x += cw
        }
        return Triple(pill, close, cells)
    }

    private fun searchTap(x: Float) {
        val (pill, close, cells) = searchLayout()
        when {
            x >= close.left && x <= close.right -> {
                host.haptic(HapticFeedbackConstants.KEYBOARD_TAP)
                endEmojiSearch()
            }
            else -> cells.firstOrNull { x >= it.first.left && x < it.first.right }?.let { (_, e) ->
                host.haptic(HapticFeedbackConstants.KEYBOARD_TAP)
                typeEmoji(e)
            }
        }
    }

    private fun drawEmojiSearchStrip(canvas: Canvas, pal: Palette, al: Float) {
        val (pill, close, cells) = searchLayout()
        fill.color = alpha(pal.diagonal, al)
        canvas.drawRoundRect(pill, pill.height() / 2, pill.height() / 2, fill)
        val fg = alpha(pal.onDiagonal, al)
        fill.color = fg
        val iw = host.dp(18f)
        Icons.draw(canvas, Icons.Glyph.SEARCH, pill.left + host.dp(8f) + iw / 2, pill.centerY(), iw, fill)
        Icons.draw(canvas, Icons.Glyph.DISCARD, close.centerX(), close.centerY(), host.dp(18f), fill)
        val q = emojiQuery.orEmpty()
        label.textSize = host.dp(15f)
        label.textAlign = Paint.Align.LEFT
        val textLeft = pill.left + host.dp(12f) + iw
        val room = close.left - textLeft - host.dp(2f)
        val shown = if (q.isEmpty()) host.string(R.string.emoji_search) else q
        label.color = if (q.isEmpty()) alpha(pal.onDiagonal, al * 0.6f) else fg
        // the end of a long search shows (where the typing is)
        var fit = shown
        while (fit.length > 1 && label.measureText(fit) > room) fit = fit.drop(1)
        val baseline = pill.centerY() - (label.ascent() + label.descent()) / 2
        canvas.drawText(fit, textLeft, baseline, label)
        if (q.isNotEmpty()) {
            val cx = textLeft + label.measureText(fit) + host.dp(1.5f)
            fill.color = alpha(pal.pressed, al)
            canvas.drawRect(cx, pill.top + host.dp(9f), cx + host.dp(2f), pill.bottom - host.dp(9f), fill)
        }
        label.textAlign = Paint.Align.CENTER
        if (cells.isEmpty() && q.isNotBlank()) {
            label.textSize = host.dp(13f)
            label.color = alpha(pal.onCardinal, al * 0.6f)
            val area = RectF(pill.right, strip.top, slots[2].right, strip.bottom)
            canvas.drawText(host.string(R.string.emoji_search_none), area.centerX(), area.centerY() - (label.ascent() + label.descent()) / 2, label)
            return
        }
        for ((r, e) in cells) {
            label.textSize = min(r.width(), r.height()) * EMOJI_SIZE
            label.color = alpha(Color.BLACK, al)
            canvas.drawText(e, r.centerX(), r.centerY() - (label.ascent() + label.descent()) / 2, label)
        }
    }

    /** The search bar atop the panel. */
    private fun drawEmojiSearchBar(canvas: Canvas, pal: Palette, al: Float) {
        val r = emojiSearch
        if (r.isEmpty) return
        fill.color = alpha(pal.diagonal, al)
        canvas.drawRoundRect(r, r.height() / 2, r.height() / 2, fill)
        fill.color = alpha(pal.onDiagonal, al)
        val iw = host.dp(18f)
        Icons.draw(canvas, Icons.Glyph.SEARCH, r.left + host.dp(12f) + iw / 2, r.centerY(), iw, fill)
        label.textSize = host.dp(15f)
        label.textAlign = Paint.Align.LEFT
        label.color = alpha(pal.onDiagonal, al * 0.7f)
        canvas.drawText(host.string(R.string.emoji_search), r.left + host.dp(18f) + iw, r.centerY() - (label.ascent() + label.descent()) / 2, label)
        label.textAlign = Paint.Align.CENTER
    }

    /** Lays the grid out: a heading, then rows of emoji, for recents (if any) and each group. */
    private fun layoutEmoji() {
        val set = host.emoji()
        if (emojiGrid.isEmpty || set == null) { emojiCells = emptyList(); emojiSections = emptyList(); emojiContent = 0f; return }
        val memory = host.emojiMemory()
        val cols = max(EMOJI_MIN_COLUMNS, (emojiGrid.width() / host.dp(EMOJI_CELL_DP)).toInt())
        val cw = emojiGrid.width() / cols
        val ch = min(cw, host.dp(EMOJI_CELL_DP + 6f))
        val head = host.dp(EMOJI_HEADING_DP)
        val cells = mutableListOf<EmojiCell>()
        val sections = mutableListOf<EmojiSection>()
        var y = 0f
        fun section(id: String, items: List<Pair<String, EmojiSet.Emoji?>>) {
            if (items.isEmpty()) return
            sections += EmojiSection(id, y)
            y += head
            for ((i, item) in items.withIndex()) {
                val x = (i % cols) * cw
                val top = y + (i / cols) * ch
                cells += EmojiCell(item.first, item.second, RectF(x, top, x + cw, top + ch))
            }
            y += ((items.size + cols - 1) / cols) * ch
        }
        section(RECENT_TAB, emojiRecents.filter { drawable(it) }.map { it to set.find(it) })
        for (g in set.groups) section(g.id, g.emoji.filter { drawable(it.text) }.map { e ->
            (if (e.tones) EmojiTones.apply(e.text, memory?.tone(e.text) ?: 0) else e.text) to e
        })
        emojiCells = cells
        emojiSections = sections
        emojiContent = y + host.dp(8f)
        emojiScroll = clampScroll(emojiScroll)
    }

    /** Whether this phone's emoji font has [e] (a newer one than it knows would show as an empty box). */
    private fun drawable(e: String): Boolean = !glyphsKnown || drawableCache.getOrPut(e) { runCatching { label.hasGlyph(e) }.getOrDefault(true) }
    /** Whether the font can be asked at all: it knows 😀 (without an emoji font, nothing is left out). */
    private val glyphsKnown by lazy { runCatching { label.hasGlyph("\uD83D\uDE00") }.getOrDefault(false) }
    private val drawableCache = HashMap<String, Boolean>()

    private fun emojiCellAt(x: Float, y: Float): EmojiCell? {
        val cy = y - emojiGrid.top + emojiScroll
        val cx = x - emojiGrid.left
        return emojiCells.firstOrNull { it.rect.contains(cx, cy) }
    }

    /** The group the grid is scrolled to: its tab is lit. */
    private fun emojiSectionNow(): String? = emojiSections.lastOrNull { it.top <= emojiScroll + host.dp(1f) }?.id ?: emojiSections.firstOrNull()?.id

    /** A tab: straight to its group (recents, when there are none, to the top). */
    private fun emojiJump(id: String) {
        host.cancel(emojiFling)
        emojiScroll = clampScroll(emojiSections.firstOrNull { it.id == id }?.top ?: 0f)
        host.invalidate()
    }

    private fun emojiMove(t: Touch, x: Float, y: Float, time: Long) {
        t.choices?.let {
            val hot = t.choiceRects.indexOfFirst { r -> x >= r.left && x < r.right }
                .let { i -> if (i >= 0) i else if (x < t.choiceRects.first().left) 0 else t.choiceRects.lastIndex }
            if (hot != t.hot) { t.hot = hot; host.haptic(HapticFeedbackConstants.CLOCK_TICK); host.invalidate() }
            return
        }
        if (!t.emojiScrolling && (abs(y - t.y0) > host.dp(EMOJI_SLOP_DP) || abs(x - t.x0) > host.dp(EMOJI_SLOP_DP))) {
            t.emojiScrolling = true
            host.cancel(t.hold)
        }
        if (t.emojiScrolling) {
            val dy = y - t.lastY
            emojiScroll = clampScroll(emojiScroll - dy)
            if (time > t.lastAt) t.speed = -dy / (time - t.lastAt)
            host.invalidate()
        }
        t.lastY = y; t.lastAt = time
    }

    private fun emojiUp(t: Touch, x: Float, y: Float) {
        val memory = host.emojiMemory()
        val choices = t.choices
        when {
            // a tone picked from the hold: typed, and remembered for that emoji
            choices != null -> choices.getOrNull(t.hot)?.let { e ->
                val base = t.emojiCell?.emoji?.text ?: return@let
                memory?.setTone(base, t.hot)
                typeEmoji(e)
                layoutEmoji()
            }
            t.emojiScrolling -> if (abs(t.speed) > host.dp(FLING_START_DP_PER_MS)) { flingSpeed = t.speed; host.post(emojiFling, 16L) }
            else -> t.emojiCell?.let { c -> if (emojiCellAt(x, y) === c) typeEmoji(c.text) }
        }
    }

    private fun typeEmoji(e: String) {
        host.type(e)
        host.emojiMemory()?.used(e)
    }

    /** An emoji that takes a skin tone, held: the six choices above it, the remembered one lit. */
    private fun emojiTones(t: Touch) {
        val cell = t.emojiCell ?: return
        val base = cell.emoji?.takeIf { it.tones }?.text ?: return
        if (t.emojiScrolling) return
        val choices = listOf(base) + (1..5).map { EmojiTones.apply(base, it) }
        t.choices = choices
        t.hot = host.emojiMemory()?.tone(base) ?: 0
        host.haptic(HapticFeedbackConstants.LONG_PRESS)
        val r = RectF(cell.rect).apply { offset(emojiGrid.left, emojiGrid.top - emojiScroll) }
        val w = min(host.dp(EMOJI_CHOICE_DP), (keysRight - keysLeft) / choices.size)
        val h = r.height()
        val total = w * choices.size
        var left = r.centerX() - w / 2
        if (left + total > keysRight) left = keysRight - total
        if (left < keysLeft) left = keysLeft
        val top = max(card.top, r.top - h - host.dp(6f))
        t.choiceRects.clear()
        for (i in choices.indices) t.choiceRects += RectF(left + i * w, top, left + (i + 1) * w, top + h)
        host.invalidate()
    }

    private val emojiTitles = mapOf(
        RECENT_TAB to R.string.emoji_recent, "smileys" to R.string.emoji_smileys, "people" to R.string.emoji_people,
        "animals" to R.string.emoji_animals, "food" to R.string.emoji_food, "activities" to R.string.emoji_activities,
        "travel" to R.string.emoji_travel, "objects" to R.string.emoji_objects, "symbols" to R.string.emoji_symbols, "flags" to R.string.emoji_flags,
    )

    /** The grid: each group's heading and its emoji, clipped to the grid, the one under a finger lit. */
    private fun drawEmojiPanel(canvas: Canvas, pal: Palette, al: Float) {
        drawEmojiSearchBar(canvas, pal, al)
        val g = emojiGrid
        if (g.isEmpty) return
        val saved = canvas.save()
        canvas.clipRect(g)
        val off = g.top - emojiScroll
        label.textAlign = Paint.Align.LEFT
        label.textSize = host.dp(12f)
        label.color = alpha(pal.onCardinal, 0.75f * al)
        for (sec in emojiSections) {
            val y = off + sec.top
            if (y > g.bottom || y + host.dp(EMOJI_HEADING_DP) < g.top) continue
            canvas.drawText(emojiTitles[sec.id]?.let { host.string(it) }?.ifEmpty { null } ?: sec.id, g.left + host.dp(10f), y + host.dp(17f), label)
        }
        label.textAlign = Paint.Align.CENTER
        val lit = touches.values.firstOrNull { it.onEmoji && !it.emojiScrolling && it.choices == null }?.emojiCell
        for (c in emojiCells) {
            val top = off + c.rect.top
            if (top > g.bottom || top + c.rect.height() < g.top) continue
            val r = RectF(c.rect).apply { offset(g.left, off) }
            if (c === lit) {
                fill.color = alpha(pal.pressed, 0.18f * al)
                canvas.drawRoundRect(r, host.dp(10f), host.dp(10f), fill)
            }
            label.textSize = min(r.width(), r.height()) * EMOJI_SIZE
            label.color = alpha(Color.BLACK, al)
            canvas.drawText(c.text, r.centerX(), r.centerY() - (label.ascent() + label.descent()) / 2, label)
        }
        canvas.restoreToCount(saved)
    }

    /** A group's tab: a clock for recents, else the group's first emoji; the group in view on a pill. */
    private fun drawEmojiTab(canvas: Canvas, pal: Palette, al: Float, k: Key) {
        val r = k.rect
        if (emojiSectionNow() == k.label) {
            fill.color = alpha(pal.diagonal, al)
            val s = min(r.width(), r.height()) * 0.86f
            canvas.drawRoundRect(r.centerX() - s / 2, r.centerY() - s / 2, r.centerX() + s / 2, r.centerY() + s / 2, s / 2, s / 2, fill)
        }
        if (k.label == RECENT_TAB) {
            fill.color = alpha(pal.onDiagonal, al)
            Icons.draw(canvas, Icons.Glyph.HISTORY, r.centerX(), r.centerY(), host.dp(19f), fill)
            return
        }
        val e = host.emoji()?.groups?.firstOrNull { it.id == k.label }?.emoji?.firstOrNull()?.text ?: return
        label.textSize = min(host.dp(18f), r.width() * 0.62f)
        label.color = alpha(Color.BLACK, al)
        canvas.drawText(e, r.centerX(), r.centerY() - (label.ascent() + label.descent()) / 2, label)
    }

    // ---------------------------------------------------------------- the cursor pad (space held)

    /** The fingers on the cursor pad, the one driving it, and the drag's state (as the voice bar's pad). */
    private val padFingers = LinkedHashSet<Int>()
    private var padTouch = -1
    private var padSelecting = false
    private var padMoved = false
    private var padX = 0f
    private var padY = 0f
    private var padAccX = 0f
    private var padAccY = 0f
    /** The arrow target a tap landed on (one step that way), or null. */
    private var padArrow: IntArray? = null
    private val padHold = Runnable {
        if (padFingers.isEmpty() || padMoved) return@Runnable
        padSelecting = true
        host.haptic(HapticFeedbackConstants.LONG_PRESS)
        host.stickSelect()
        host.invalidate()
    }

    /** Space held: the letters give way to the cursor pad, and [t] (still down) drives it from where it is. */
    private fun openCursorPad(t: Touch) {
        t.done = true
        finishSpace(t) // the space was never typed: its press is over
        t.key = null
        host.haptic(HapticFeedbackConstants.LONG_PRESS)
        page = Page.CURSOR
        build()
        padDown(t, t.nowX, t.nowY, arrows = false)
        host.invalidate()
    }

    /** The cursor pad's arrow targets: (dx, dy) and where each is drawn, as the voice bar's pad has them. */
    private fun padArrows(r: RectF): List<Pair<IntArray, RectF>> {
        val cx = r.centerX()
        val i = host.dp(8f); val long = host.dp(64f)
        val col = long / 2 + host.dp(6f)
        return listOf(
            intArrayOf(-1, 0) to RectF(r.left + i, r.top + i, cx - col, r.bottom - i),
            intArrayOf(1, 0) to RectF(cx + col, r.top + i, r.right - i, r.bottom - i),
            intArrayOf(0, -1) to RectF(cx - long / 2, r.top + i, cx + long / 2, r.top + i + host.dp(30f)),
            intArrayOf(0, 1) to RectF(cx - long / 2, r.bottom - i - host.dp(30f), cx + long / 2, r.bottom - i),
        )
    }

    private fun padArrowAt(x: Float, y: Float): IntArray? {
        if (!cursorPad.contains(x, y)) return null
        val a = padArrows(cursorPad)
        return when {
            x < a[0].second.right -> a[0].first
            x > a[1].second.left -> a[1].first
            y < cursorPad.centerY() -> a[2].first
            else -> a[3].first
        }
    }

    private fun padDown(t: Touch, x: Float, y: Float, arrows: Boolean) {
        t.onPad = true
        t.nowX = x; t.nowY = y
        if (padFingers.isNotEmpty()) {
            // another finger takes over the dragging while the first stays down: a selection can run
            // longer than one sweep of the thumb
            padFingers += t.id
            padTouch = t.id; padX = x; padY = y
            padMoved = true
            host.cancel(padHold)
            host.invalidate()
            return
        }
        padFingers += t.id
        padTouch = t.id
        padArrow = if (arrows) padArrowAt(x, y) else null
        padSelecting = false
        padMoved = false
        padX = x; padY = y; padAccX = 0f; padAccY = 0f
        host.stickStart()
        host.post(padHold, PAD_HOLD_MS)
        host.invalidate()
    }

    private fun padMove(x: Float, y: Float) {
        padAccX += x - padX
        padAccY += y - padY
        padX = x; padY = y
        if (!padMoved && (abs(padAccX) > host.dp(4f) || abs(padAccY) > host.dp(4f))) {
            padMoved = true
            host.cancel(padHold)
        }
        val cs = host.dp(PAD_COL_DP)
        val ls = host.dp(PAD_LINE_DP)
        val cols = (padAccX / cs).toInt()
        val lines = (padAccY / ls).toInt()
        if (cols != 0 || lines != 0) {
            padAccX -= cols * cs
            padAccY -= lines * ls
            host.stickStep(cols, lines, padSelecting)
        }
        host.invalidate()
    }

    private fun padUp(t: Touch) {
        padFingers -= t.id
        if (padFingers.isNotEmpty()) {
            // the finger left down drives it now, from where it is
            if (padTouch == t.id) touches[padFingers.last()]?.let { o -> padTouch = o.id; padX = o.nowX; padY = o.nowY }
            return
        }
        host.cancel(padHold)
        val arrow = padArrow
        // a tap on an arrow: one step that way
        if (arrow != null && !padMoved && !padSelecting) host.stickStep(arrow[0], arrow[1], false)
        if (padMoved && !padSelecting) host.stickTap()
        padArrow = null
        padSelecting = false
        padTouch = -1
        host.stickEnd()
    }

    private val chipActions = listOf(Bar.EditAction.SELECT_ALL, Bar.EditAction.CUT, Bar.EditAction.COPY, Bar.EditAction.PASTE, Bar.EditAction.DELETE)

    private fun chipEnabled(i: Int) = when (chipActions.getOrNull(i)) {
        Bar.EditAction.CUT, Bar.EditAction.COPY -> host.hasSelection()
        Bar.EditAction.PASTE -> host.canPaste()
        null -> false
        else -> true
    }

    private fun chipTap(i: Int) { if (chipEnabled(i)) host.edit(chipActions[i]) }

    private fun held(t: Touch) {
        if (t.onHandle) { if (touches[t.id] === t) startResize(t); return }
        if (t.onEmoji) { if (touches[t.id] === t) emojiTones(t); return }
        val k = t.key ?: return
        if (t.done || touches[t.id] !== t) return
        // space held still: the cursor pad, the holding finger already driving it
        if (k.kind == Kind.SPACE) { if (!t.sliding && page != Page.PAD) openCursorPad(t); return }
        // ⋮ on a symbol or cursor page still switches directly to Gboard on hold.
        if (k.kind == Kind.MENU) {
            t.done = true
            host.haptic(HapticFeedbackConstants.LONG_PRESS)
            host.gboard()
            return
        }
        val choices = choicesFor(k)
        if (choices.isEmpty()) return
        t.choices = choices
        t.hot = 0
        host.haptic(HapticFeedbackConstants.LONG_PRESS)
        if (isLetterComma(k)) { layoutDpad(t, k, choices); host.invalidate(); return }
        // a row of choices above the key, kept on the panel
        val w = min(host.dp(CHOICE_W_DP), (keysRight - keysLeft) / choices.size)
        val h = k.rect.height()
        val total = w * choices.size
        var left = k.rect.centerX() - w / 2
        if (left + total > keysRight) left = keysRight - total
        left = max(keysLeft, left)
        val top = k.rect.top - host.dp(6f) - h
        t.choiceRects.clear()
        for (i in choices.indices) t.choiceRects += RectF(left + i * w, top, left + (i + 1) * w, top + h)
        // Keep the default under the finger even when the popup is clamped at an edge.
        // Accents occupy the remaining slots and require sliding away from the held key.
        val defaultSlot = t.choiceRects.indices.minBy { abs(t.choiceRects[it].centerX() - t.x0) }
        if (defaultSlot != 0) t.choices = choices.drop(1).toMutableList().apply { add(defaultSlot, choices.first()) }
        t.hot = defaultSlot
        t.defaultHot = defaultSlot
        host.invalidate()
    }

    private fun isLetterComma(k: Key?) = page == Page.LETTERS && k?.kind == Kind.CHAR && k.label == ","

    /**
     * The comma hold's D-pad: each choice a bubble on its own side of the key, the gear above, the
     * smiley to the left, Cycle (when there's a word to cycle) to the right. Let go without sliding:
     * emoji, as before.
     */
    private fun layoutDpad(t: Touch, k: Key, choices: List<String>) {
        val s = host.dp(DPAD_DP)
        val gap = host.dp(2f)
        val cx = k.rect.centerX()
        val cy = k.rect.centerY()
        t.choiceRects.clear()
        for (c in choices) {
            val (ox, oy) = when (c) {
                COMMA_SETTINGS -> cx to k.rect.top - gap - s / 2
                COMMA_EMOJI -> k.rect.left - gap - s / 2 to cy
                else -> k.rect.right + gap + s / 2 to cy
            }
            val x = ox.coerceIn(keysLeft + s / 2, keysRight - s / 2)
            t.choiceRects += RectF(x - s / 2, oy - s / 2, x + s / 2, oy + s / 2)
        }
        t.hot = choices.indexOf(COMMA_EMOJI)
        t.defaultHot = t.hot
    }

    /**
     * Which D-pad choice the finger points at: the bubble it's on, else the way it has slid from
     * where it came down (within 60° of that choice's side). Barely moved: the default (emoji).
     * Slid down or off to a side with nothing: none, and letting go does nothing.
     */
    private fun dpadHot(t: Touch, x: Float, y: Float): Int {
        t.choiceRects.indexOfFirst { it.contains(x, y) }.let { if (it >= 0) return it }
        val dx = x - t.x0
        val dy = y - t.y0
        val dist = kotlin.math.hypot(dx, dy)
        if (dist < host.dp(DPAD_DEAD_DP)) return t.defaultHot
        var best = -1
        var bestDot = 0.5f
        for ((i, c) in (t.choices ?: return -1).withIndex()) {
            val (ux, uy) = DPAD_DIRS[c] ?: continue
            val dot = (dx * ux + dy * uy) / dist
            if (dot > bestDot) { best = i; bestDot = dot }
        }
        return best
    }

    private fun commitHeldChoice(t: Touch, choice: String) {
        when (choice) {
            COMMA_EMOJI -> showEmojiPanel()
            COMMA_SETTINGS -> host.settings()
            COMMA_CYCLE -> host.cycle()
            else -> { typeChar(choice); backToLetters(choice) }
        }
    }

    private fun choicesFor(k: Key): List<String> {
        if (k.kind != Kind.CHAR) return emptyList()
        if (isLetterComma(k)) return buildList {
            if (host.emoji() != null) add(COMMA_EMOJI)
            add(COMMA_SETTINGS)
            if (cycleReady) add(COMMA_CYCLE)
        }
        val base = k.label.lowercase()
        val s = k.sub + (if (page == Page.LETTERS) CORNER_SUBS[base] ?: "" else "") + (ACCENTS[base] ?: "") +
            (if (page != Page.PAD) DIGIT_HOLDS[base] ?: "" else "")
        return (if (upper) s.uppercase() else s).map { it.toString() }
    }

    /** ⌫: a letter off the emoji search while searching, else the field's. */
    private fun back(repeat: Boolean) {
        val q = emojiQuery
        if (searching && q != null) { emojiQuery = q.dropLast(1); host.invalidate() } else host.key(Bar.Key.DELETE, repeat)
    }

    private fun commit(k: Key, t: Touch? = null) {
        if (searching && k.kind == Kind.SPACE) { typeChar(" "); return }
        if (searching && k.kind == Kind.ENTER) { endEmojiSearch(); return }
        when (k.kind) {
            Kind.CHAR -> { typeChar(if (upper) k.label.uppercase() else k.label, t?.takeIf { k.isLetter() }?.let { evidence(it, k) }); backToLetters(k.label) }
            Kind.SPACE -> {
                val tap = t?.let { evidence(it, k) }
                if (tap == null) host.type(" ") else host.typeTap(" ", tap)
                // as Gboard and iOS do: a space ends the run of symbols, so the next word is letters
                if (page == Page.NUMBERS || page == Page.SYMBOLS) { page = Page.LETTERS; build() }
            }
            Kind.ENTER -> host.key(Bar.Key.ENTER, false)
            Kind.PAGE -> { page = k.to ?: Page.LETTERS; build() }
            Kind.SHIFT -> tapShift()
            Kind.MENU -> host.menu(RectF(k.rect))
            Kind.HAND_FULL -> { hand = null; host.handChanged(null) }
            Kind.HAND_MOVE -> { val to = if (hand == Hand.LEFT) Hand.RIGHT else Hand.LEFT; hand = to; host.handChanged(to) }
            Kind.EMOJI_TAB -> emojiJump(k.label)
            Kind.BACK, Kind.SPACER -> Unit
        }
    }

    /**
     * voicebar-o0ik, as Gboard and iOS: ?123 and =\< stay up while you type symbols and digits; an
     * apostrophe goes back to the letters, since a contraction or possessive carries straight on
     * ("don't", "Sam's"). Space goes back too (in [commit]).
     */
    private fun backToLetters(typed: String) {
        if ((page != Page.NUMBERS && page != Page.SYMBOLS) || typed !in APOSTROPHES) return
        page = Page.LETTERS
        build()
    }

    private fun evidence(t: Touch, k: Key): TapEvidence? {
        val grid = t.grid?.takeIf { page == Page.LETTERS && it === letterGrid() } ?: return null
        val down = grid.normalized(t.x0, t.y0) ?: return null
        val roll = grid.normalized(t.rollX, t.rollY)
        val kind = when {
            roll != null -> TapEvidence.Kind.ROLL
            t.overlapped -> TapEvidence.Kind.OVERLAP
            else -> TapEvidence.Kind.DIRECT
        }
        val x = if (roll == null) t.x0 else t.rollX
        val y = if (roll == null) t.y0 else t.rollY
        val r = k.rect
        val center = if (k.kind == Kind.SPACE) y >= r.centerY() - r.height() * SPACE_CORE
            else abs(x - r.centerX()) < r.width() * TAP_CORE && abs(y - r.centerY()) < r.height() * TAP_CORE
        return TapEvidence(grid, t.base?.label?.singleOrNull(), k.label.single(), down, roll, center, kind, t.cadence)
    }

    private fun typeChar(s: String, evidence: TapEvidence? = null) {
        val q = emojiQuery
        if (searching && q != null) {
            if (q.length < EMOJI_QUERY_MAX) emojiQuery = q + s.lowercase()
            if (shift == Shift.ONCE) shift = Shift.OFF
            host.invalidate()
            return
        }
        if (evidence == null) host.type(s) else host.typeTap(s, evidence)
        if (shift == Shift.ONCE) shift = Shift.OFF
    }

    private fun tapShift() {
        val now = android.os.SystemClock.uptimeMillis()
        val wasUpper = upper
        shift = when {
            now - lastShiftTap < DOUBLE_TAP_MS -> Shift.LOCK
            shift == Shift.LOCK || shift == Shift.ONCE -> Shift.OFF
            wasUpper -> { autoOff = true; Shift.OFF } // the field's own capital, turned off
            else -> Shift.ONCE
        }
        lastShiftTap = now
    }

    /** The suggestion in strip slot [i]: the best in the middle, the next two either side. */
    private fun slotWord(i: Int) = when (i) { 0 -> 1; 1 -> 0; else -> 2 }

    // ---------------------------------------------------------------- drawing

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = AppFont.regular() }
    private val bounds = android.graphics.Rect()
    private val path = Path()
    private var tonalSource: Palette? = null
    private var tonalPalette: Palette? = null
    private var contrastPalette: Palette? = null
    private val contrastCache = HashMap<Long, KeyContrast.Colors>()

    private fun keyColors(pal: Palette, fill: Int, ink: Int): KeyContrast.Colors {
        if (contrastPalette !== pal) { contrastPalette = pal; contrastCache.clear() }
        val id = (fill.toLong() shl 32) or (ink.toLong() and 0xffffffffL)
        contrastCache[id]?.let { return it }
        // Retain a bounded cache across draws; palette changes invalidate the surface too.
        if (contrastCache.size >= 128) contrastCache.clear()
        return KeyContrast.resolve(fill, ink, pal.disc).also { contrastCache[id] = it }
    }

    private fun alpha(c: Int, a: Float) = ColorUtils.setAlphaComponent(c, (Color.alpha(c) * a.coerceIn(0f, 1f)).toInt())

    /** The keys and swipe trail share the bar's app-colored surface, without a separate card. */
    fun cardColor(pal: Palette) = pal.disc

    internal fun keyboardPalette(source: Palette): Palette {
        tonalPalette?.let { if (tonalSource === source) return it }
        tonalSource = source
        return Palette.keyboardPalette(source).also { tonalPalette = it }
    }

    /** The same M3 drag handle (see [DragHandle]) marks the voice bar and every keyboard page. */
    fun drawHandle(canvas: Canvas, cx: Float, cy: Float, source: Palette, al: Float) {
        DragHandle.draw(canvas, fill, cx, cy, keyboardPalette(source).onCardinal, al) { host.dp(it) }
    }

    fun draw(canvas: Canvas, source: Palette, al: Float) {
        if (card.isEmpty) return
        val pal = keyboardPalette(source)
        if (resizing) drawGrip(canvas, pal, al)
        else drawHandle(canvas, (keysLeft + keysRight) / 2, handle.centerY(), source, al * morphFade())
        when (page) {
            Page.CURSOR -> drawCursorPad(canvas, pal, al)
            Page.EMOJI -> drawEmojiPanel(canvas, pal, al)
            else -> drawStrip(canvas, pal, al)
        }
        val pressedKeys = touches.values.filter { !it.done && it.choices == null && !it.swiping }.mapNotNull { it.key }.toSet() +
            touches.values.filter { it.swiping && it.apostrophe }.mapNotNull { apostropheKey() }
        val drawNow = android.os.SystemClock.uptimeMillis()
        if (texture.enabled) for (t in touches.values) {
            val k = t.key ?: continue
            if (t.sparked || t.done || t.swiping || t.onEmoji || k.kind == Kind.SPACER) continue
            t.sparked = true
            texture.touch(k, t.x0.coerceIn(k.rect.left, k.rect.right), t.y0.coerceIn(k.rect.top, k.rect.bottom), max(k.rect.width(), k.rect.height()), drawNow)
        }
        // with the keys' touch effects on, a key let go springs back to size instead of snapping
        if (texture.enabled) {
            for (k in wasPressed) if (k !in pressedKeys) letGo[k] = drawNow
            wasPressed = pressedKeys
            letGo.entries.removeAll { drawNow - it.value > SETTLE_MS || it.key in pressedKeys }
            if (letGo.isNotEmpty()) host.invalidate()
        } else if (letGo.isNotEmpty()) { letGo.clear(); wasPressed = emptySet() }
        val m = morph
        if (m != null) {
            // the keys that travel from a bar button: the first of each kind
            val travelers = HashMap<Kind, Key>()
            for (row in rows) for (k in row) if (k.kind in m.from) travelers.getOrPut(k.kind) { k }
            for (row in rows) for (k in row) if (k.kind != Kind.SPACER) drawMorphing(canvas, pal, al, k, m, travelers[k.kind] === k)
            return
        }
        for (row in rows) for (k in row) if (k.kind != Kind.SPACER && k !in pressedKeys) drawKey(canvas, pal, al, k, down = false)
        if (hand != null) for (k in handKeys) if (k !in pressedKeys) drawKey(canvas, pal, al, k, down = false)
        // Draw pressed keys last so they can extend over their neighbours.
        for (k in pressedKeys) if (k.kind != Kind.SPACER && (rows.any { k in it } || (hand != null && k in handKeys))) {
            drawKey(canvas, pal, al, k, down = true)
        }
        // Show the character under each finger above its key.
        for (t in touches.values) {
            if (t.onEmoji) { if (t.choices != null) drawChoices(canvas, pal, al, t); continue }
            val k = t.key ?: continue
            if (t.swiping) { drawTrail(canvas, pal, al, t); continue }
            if (t.choices != null) drawChoices(canvas, pal, al, t)
            else if (!t.done && k.kind == Kind.CHAR) drawPreview(canvas, pal, al, k)
        }
    }

    /** The handle and the strip's words, fading in over the second half of a morph. */
    private fun morphFade(): Float = morph?.let { ((it.p - 0.35f) / 0.6f).coerceIn(0f, 1f) } ?: 1f

    /** One key mid-morph: travelling from its bar button, or springing in where it lands. */
    private fun drawMorphing(canvas: Canvas, pal: Palette, al: Float, k: Key, m: Morph, traveler: Boolean) {
        val src = if (traveler) m.from[k.kind] else null
        if (src != null) {
            val t = m.p
            val end = RectF(k.rect)
            k.rect.set(src.left + (end.left - src.left) * t, src.top + (end.top - src.top) * t,
                src.right + (end.right - src.right) * t, src.bottom + (end.bottom - src.bottom) * t)
            travel = t.coerceIn(0f, 1f)
            // ☰ becomes ⋮ and the space button loses its sign: their faces come in late; ⌫ and ↵ keep theirs
            travelFace = if (k.kind == Kind.MENU || k.kind == Kind.SPACE) ((t - 0.3f) / 0.6f).coerceIn(0f, 1f) else 1f
            try { drawKey(canvas, pal, al * m.near(), k, down = false) } finally { k.rect.set(end); travel = -1f; travelFace = 1f }
            return
        }
        // a new key: in from half size and a little low, with a small overshoot, nearer ABC first
        val cx = k.rect.centerX(); val cy = k.rect.centerY()
        val far = kotlin.math.hypot(card.width(), card.height() * MORPH_Y_WEIGHT).coerceAtLeast(1f)
        val dist = (kotlin.math.hypot(cx - m.originX, (cy - m.originY) * MORPH_Y_WEIGHT) / far).coerceIn(0f, 1f)
        val d = MORPH_DELAY_MIN + MORPH_DELAY_SPREAD * dist
        val local = (m.p - d) / (1f - d)
        if (local <= 0f) return
        val e = if (local < 1f) backOut(local) else local
        val scale = 0.5f + 0.5f * e
        val saved = canvas.save()
        canvas.clipRect(card.left - card.width(), m.clipTop, card.right + card.width(), card.bottom + card.height())
        canvas.translate(0f, (1f - local.coerceAtMost(1f)) * host.dp(10f))
        canvas.scale(scale, scale, cx, cy)
        try { drawKey(canvas, pal, al * (local * 1.8f).coerceIn(0f, 1f), k, down = false) } finally { canvas.restoreToCount(saved) }
    }

    /** A spring's way from 0 to 1 over x in 0..1: Material 3 Expressive's fast spatial spring (damping 0.6), one small overshoot, settled by the end. */
    private fun backOut(x: Float): Float {
        val t = x * 7.5f; val z = 0.6f; val wd = kotlin.math.sqrt(1f - z * z)
        val raw = 1f - kotlin.math.exp(-z * t) * (kotlin.math.cos(wd * t) + z / wd * kotlin.math.sin(wd * t))
        // the last of the ringing is blended out so it lands exactly on 1
        return raw + (1f - raw) * (x * x * x)
    }

    /** The resize grip: a wider pill in the command color, ⌃ and ⌄ either side of the height. */
    private fun drawGrip(canvas: Canvas, pal: Palette, al: Float) {
        val hw = host.dp(GRIP_W_DP) / 2
        val hh = host.dp(GRIP_H_DP) / 2
        val cx = (keysLeft + keysRight) / 2; val cy = handle.centerY()
        fill.color = alpha(pal.command, al)
        canvas.drawRoundRect(cx - hw, cy - hh, cx + hw, cy + hh, hh, hh, fill)
        stroke.color = alpha(pal.onCommand, al)
        stroke.strokeWidth = host.dp(1.8f)
        val c = host.dp(3.5f)
        for ((x, up) in listOf(cx - hw + host.dp(14f) to true, cx + hw - host.dp(14f) to false)) {
            val tip = if (up) cy - c / 2 else cy + c / 2
            val wing = if (up) cy + c / 2 else cy - c / 2
            path.reset(); path.moveTo(x - c, wing); path.lineTo(x, tip); path.lineTo(x + c, wing)
            canvas.drawPath(path, stroke)
        }
        label.textSize = host.dp(12f)
        label.typeface = AppFont.bold()
        label.color = alpha(pal.onCommand, al)
        canvas.drawText(gripLabel(lastShownHeight), cx, cy - (label.descent() + label.ascent()) / 2, label)
        label.typeface = AppFont.regular()
    }

    private fun drawStrip(canvas: Canvas, pal: Palette, alIn: Float) {
        var cx = voiceButton.centerX()
        var cy = voiceButton.centerY()
        val d = host.dp(1f)
        var micInk = pal.onCardinal
        val m = morph
        val v = m?.voice
        if (v != null) {
            // the voice pill shrinks onto the mic and lets go of its color
            val t = m.p
            val c = t.coerceIn(0f, 1f)
            val h = host.dp(18f)
            val l = v.left + (cx - h - v.left) * t; val r = v.right + (cx + h - v.right) * t
            val top = v.top + (cy - h - v.top) * t; val b = v.bottom + (cy + h - v.bottom) * t
            val rad = v.height() / 2 + (h - v.height() / 2) * c
            fill.color = alpha(m.voiceFill, alIn * (1f - c) * m.near())
            canvas.drawRoundRect(l, top, r, b, rad, rad, fill)
            cx = (l + r) / 2; cy = (top + b) / 2
            micInk = ColorUtils.blendARGB(m.voiceInk, pal.onCardinal, c)
        }
        fill.color = alpha(micInk, alIn * (m?.takeIf { v != null }?.near() ?: 1f))
        canvas.drawRoundRect(cx - 3 * d, cy - 9 * d, cx + 3 * d, cy + 3 * d, 3 * d, 3 * d, fill)
        stroke.color = fill.color
        stroke.strokeWidth = 2 * d
        canvas.drawArc(cx - 6 * d, cy - 6 * d, cx + 6 * d, cy + 6 * d, 0f, 180f, false, stroke)
        canvas.drawLine(cx, cy + 6 * d, cx, cy + 10 * d, stroke)
        canvas.drawLine(cx - 4 * d, cy + 10 * d, cx + 4 * d, cy + 10 * d, stroke)
        // the cleanup key: the wand in the mic's ink, faded while its cleanup is under way
        if (cleanShown && !cleanButton.isEmpty) {
            fill.color = alpha(pal.onCardinal, alIn * morphFade() * if (clean == Clean.BUSY) 0.4f else 1f)
            Icons.draw(canvas, Icons.Glyph.AUTO_FIX, cleanButton.centerX(), cleanButton.centerY(), host.dp(22f), fill)
        }
        val al = alIn * morphFade()
        if (stripHidden) return
        if (searching) { drawEmojiSearchStrip(canvas, pal, al); return }
        offer?.let { drawOffer(canvas, pal, al, it); return }
        if (suggestions.isEmpty()) return
        // Gboard's strip: three equal cells, each wholly the word's target, parted by thin rules
        // (not boxed); no resting pill. A held cell lights for as long as the finger is on it.
        val wide = wideChoice
        val labeled = labeledStrip
        val quick = quickStrip || labeled
        for (t in touches.values) if (t.slotLit && t.slot in (if (quick) stripChoices.indices else 0..2)) {
            val r = if (wide) strip else slotRect(t.slot)
            val inset = host.dp(STRIP_PRESS_INSET_DP)
            fill.color = alpha(pal.onCardinal, al * STRIP_PRESS_ALPHA)
            val radius = host.dp(STRIP_PRESS_RADIUS_DP)
            canvas.drawRoundRect(r.left + inset, r.top + inset, r.right - inset, r.bottom - inset, radius, radius, fill)
        }
        if (wide) { drawShortcut(canvas, pal, al, strip, stripChoices[0]); return }
        if (labeled) { drawLabeledStrip(canvas, pal, al); return }
        if (quick) { drawQuickStrip(canvas, pal, al); return }
        fill.color = alpha(pal.outline, al)
        val rule = max(1f, host.dp(1f))
        for (i in 1..2) {
            val x = slots[i].left
            canvas.drawRect(x - rule / 2, strip.top + host.dp(STRIP_RULE_INSET_DP), x + rule / 2, strip.bottom - host.dp(STRIP_RULE_INSET_DP), fill)
        }
        label.textSize = host.dp(16f)
        for (i in 0..2) {
            val word = suggestions.getOrNull(slotWord(i)) ?: continue
            val r = slots[i]
            val choice = if (structuredSuggestions) stripChoices.getOrNull(slotWord(i)) else null
            if (choice?.shortcut == true) { drawShortcut(canvas, pal, al, r, choice); continue }
            val best = i == 1
            // the best word is set in bold; a correction about to go in, in the accent where it reads
            label.typeface = if (best) AppFont.bold() else AppFont.regular()
            label.color = alpha(if (best && correctionPending) KeyContrast.inkFor(pal.pressed, pal.disc) else pal.onCardinal, al)
            var shown = word
            while (shown.length > 1 && label.measureText(shown) > r.width() - host.dp(28f)) shown = shown.dropLast(1)
            if (shown != word) shown = shown.dropLast(1) + "…"
            canvas.drawText(shown, r.centerX(), r.centerY() - (label.ascent() + label.descent()) / 2, label)
        }
        label.typeface = AppFont.regular()
    }

    /** The login strip: each chip a soft rounded tile with its glyph and name over its text; the password manager's button a glyph over its name. */
    private fun drawLabeledStrip(canvas: Canvas, pal: Palette, al: Float) {
        canvas.save()
        canvas.clipRect(strip)
        val inset = host.dp(3f)
        for ((i, choice) in stripChoices.withIndex()) {
            val r = RectF(quickCell(i)).apply { inset(inset, host.dp(4f)) }
            fill.color = alpha(pal.onCardinal, al * 0.09f)
            canvas.drawRoundRect(r, host.dp(14f), host.dp(14f), fill)
            val ink = alpha(pal.onCardinal, al)
            val icon = host.dp(18f)
            val name = choice.label.orEmpty()
            if (choice.passwords) {
                fill.color = ink
                Icons.draw(canvas, choice.glyph ?: Icons.Glyph.KEY, r.centerX(), r.top + host.dp(15f), host.dp(22f), fill)
                label.textSize = host.dp(12f)
                label.typeface = AppFont.bold()
                label.color = ink
                canvas.drawText(name, r.centerX(), r.bottom - host.dp(9f), label)
                label.typeface = AppFont.regular()
                continue
            }
            val pad = host.dp(10f)
            // glyph and name on the top line, the text under them
            fill.color = alpha(pal.onCardinal, al * 0.75f)
            choice.glyph?.let { Icons.draw(canvas, it, r.left + pad + icon / 2, r.top + host.dp(15f), icon, fill) }
            label.textSize = host.dp(12f)
            label.typeface = AppFont.bold()
            label.color = alpha(pal.onCardinal, al * 0.75f)
            label.textAlign = Paint.Align.LEFT
            canvas.drawText(name, r.left + pad + (if (choice.glyph != null) icon + host.dp(5f) else 0f), r.top + host.dp(19f), label)
            label.textSize = host.dp(15f)
            label.typeface = AppFont.regular()
            label.color = ink
            val shown = android.text.TextUtils.ellipsize(choice.text, android.text.TextPaint(label), r.width() - 2 * pad, android.text.TextUtils.TruncateAt.MIDDLE).toString()
            canvas.drawText(shown, r.left + pad, r.bottom - host.dp(10f), label)
            label.textAlign = Paint.Align.CENTER
        }
        canvas.restore()
    }

    /** The shortcut row's keys across the strip, as the voice bar draws them; one that can't act now is dimmed where it is. */
    private fun drawQuickStrip(canvas: Canvas, pal: Palette, al: Float) {
        val d = host.dp(1f)
        val size = host.dp(20f)
        for ((i, choice) in stripChoices.withIndex()) {
            val key = choice.quickKey ?: continue
            val r = quickCell(i)
            val lit = host.quickLit(key)
            val ink = if (lit) KeyContrast.inkFor(pal.pressed, pal.disc) else pal.onCardinal
            fill.color = alpha(ink, al * if (host.quickEnabled(key)) 0.82f else 0.3f)
            QuickKey.draw(canvas, key, r.centerX(), r.centerY(), size, d, fill, stroke, lit, host.hasSelection())
        }
    }

    /** An extension's suggestion alone across the strip: the whole of it, in the word's ink (a long one is cut in the middle). */
    private fun drawShortcut(canvas: Canvas, pal: Palette, al: Float, r: RectF, choice: StripChoice) {
        label.textSize = host.dp(15f)
        label.typeface = AppFont.bold()
        label.color = alpha(pal.onCardinal, al)
        val shown = android.text.TextUtils.ellipsize(choice.text, android.text.TextPaint(label), r.width() - host.dp(20f),
            android.text.TextUtils.TruncateAt.MIDDLE).toString()
        canvas.drawText(shown, r.centerX(), r.centerY() - (label.ascent() + label.descent()) / 2, label)
        label.typeface = AppFont.regular()
    }

    /** The cursor pad: its chips across the top (as the voice bar's), the pad with its faint arrows and hint. */
    private fun drawCursorPad(canvas: Canvas, pal: Palette, al: Float) {
        val glyphs = listOf(Icons.Glyph.SELECT_ALL, Icons.Glyph.CUT, Icons.Glyph.COPY, Icons.Glyph.PASTE, Icons.Glyph.BACKSPACE)
        val names = listOf(R.string.dock_select_all, R.string.dock_cut, R.string.dock_copy, R.string.dock_paste, R.string.dock_delete)
        for ((i, r) in padChips.withIndex()) {
            val down = touches.values.any { it.chip == i && padChips[i].contains(it.nowX, it.nowY) }
            val a = al * if (chipEnabled(i)) 1f else CHIP_DISABLED_ALPHA
            fill.color = alpha(if (down) pal.pressed else pal.diagonal, a)
            canvas.drawRoundRect(r, r.height() / 2, r.height() / 2, fill)
            val fg = alpha(if (down) pal.onPressed else pal.onDiagonal, a)
            val iw = host.dp(18f)
            label.textSize = host.dp(13f)
            var name = host.string(names[i])
            if (i == 0 && iw + host.dp(6f) + label.measureText(name) > r.width() - host.dp(16f)) name = host.string(R.string.dock_all)
            if (iw + host.dp(6f) + label.measureText(name) > r.width() - host.dp(12f)) name = ""
            val total = if (name.isEmpty()) iw else iw + host.dp(6f) + label.measureText(name)
            val x0 = r.centerX() - total / 2
            fill.color = fg
            Icons.draw(canvas, glyphs[i], x0 + iw / 2, r.centerY(), iw, fill)
            if (name.isNotEmpty()) {
                label.color = fg
                label.textAlign = Paint.Align.LEFT
                canvas.drawText(name, x0 + iw + host.dp(6f), r.centerY() - (label.ascent() + label.descent()) / 2, label)
                label.textAlign = Paint.Align.CENTER
            }
        }
        val r = cursorPad
        if (r.isEmpty) return
        fill.color = alpha(pal.bloomKey, al)
        canvas.drawRoundRect(r, keyRadius * FN_ROUNDNESS, keyRadius * FN_ROUNDNESS, fill)
        val active = padFingers.isNotEmpty()
        if (!padSelecting) for ((d, a) in padArrows(r)) {
            val hot = active && !padMoved && padArrow?.contentEquals(d) == true
            fill.color = alpha(if (hot) pal.pressed else pal.onBloomKey, (if (hot) 0.22f else if (d[0] != 0) 0.03f else 0.045f) * al)
            canvas.drawRoundRect(a, host.dp(20f), host.dp(20f), fill)
            stroke.color = alpha(if (hot) pal.pressed else pal.onBloomKey, (if (hot) 1f else 0.28f) * al)
            stroke.strokeWidth = host.dp(2f)
            val c = host.dp(5f)
            val ax = when { d[0] < 0 -> a.left + host.dp(20f); d[0] > 0 -> a.right - host.dp(20f); else -> a.centerX() }
            val ay = a.centerY()
            path.reset()
            when {
                d[0] < 0 -> { path.moveTo(ax + c * 0.6f, ay - c); path.lineTo(ax - c * 0.6f, ay); path.lineTo(ax + c * 0.6f, ay + c) }
                d[0] > 0 -> { path.moveTo(ax - c * 0.6f, ay - c); path.lineTo(ax + c * 0.6f, ay); path.lineTo(ax - c * 0.6f, ay + c) }
                d[1] < 0 -> { path.moveTo(ax - c, ay + c * 0.6f); path.lineTo(ax, ay - c * 0.6f); path.lineTo(ax + c, ay + c * 0.6f) }
                else -> { path.moveTo(ax - c, ay - c * 0.6f); path.lineTo(ax, ay + c * 0.6f); path.lineTo(ax + c, ay - c * 0.6f) }
            }
            canvas.drawPath(path, stroke)
        }
        label.textSize = host.dp(13f)
        label.color = alpha(pal.onBloomKey, 0.8f * al)
        val msg = host.string(if (padSelecting) R.string.dock_pad_selecting_more else R.string.dock_pad_hint)
        val room = r.width() - host.dp(80f)
        val shown = android.text.TextUtils.ellipsize(msg, android.text.TextPaint(label), room, android.text.TextUtils.TruncateAt.END).toString()
        canvas.drawText(shown, r.centerX(), r.centerY() - (label.ascent() + label.descent()) / 2, label)
        // the finger driving it, where it is on the pad
        if (active) touches[padTouch]?.let { t ->
            val px = t.nowX.coerceIn(r.left, r.right)
            val py = t.nowY.coerceIn(r.top, r.bottom)
            fill.color = alpha(pal.pressed, 0.22f * al)
            canvas.drawCircle(px, py, host.dp(26f), fill)
            fill.color = alpha(pal.pressed, al)
            canvas.drawCircle(px, py, host.dp(6f), fill)
        }
    }

    /** The offer in the strip: ✕ at its start, then what it offers, with a check, in the strip's bold. */
    private fun drawOffer(canvas: Canvas, pal: Palette, al: Float, text: String) {
        val no = RectF(strip.left, strip.top, strip.left + host.dp(OFFER_NO_DP), strip.bottom)
        stroke.color = alpha(pal.onCardinal, al * 0.7f)
        stroke.strokeWidth = host.dp(1.8f)
        val c = host.dp(5f)
        canvas.drawLine(no.centerX() - c, no.centerY() - c, no.centerX() + c, no.centerY() + c, stroke)
        canvas.drawLine(no.centerX() - c, no.centerY() + c, no.centerX() + c, no.centerY() - c, stroke)
        fill.color = alpha(pal.outline, al)
        canvas.drawRect(no.right, strip.top + host.dp(10f), no.right + max(1f, host.dp(1f)), strip.bottom - host.dp(10f), fill)
        label.textSize = host.dp(15f)
        label.typeface = AppFont.bold()
        label.color = alpha(pal.onBloomKey, al)
        val room = strip.right - no.right - host.dp(16f)
        var shown = "✓  $text"
        while (shown.length > 4 && label.measureText(shown) > room) shown = shown.dropLast(2) + "…"
        canvas.drawText(shown, (no.right + strip.right) / 2, strip.centerY() - (label.ascent() + label.descent()) / 2, label)
        label.typeface = AppFont.regular()
    }

    // ---------------------------------------------------------------- the press (Material 3 Expressive)

    private fun drawKey(canvas: Canvas, pal: Palette, al: Float, k: Key, down: Boolean) {
        if (k.kind == Kind.EMOJI_TAB) { drawEmojiTab(canvas, pal, al, k); return }
        val r = k.rect
        val fn = k.kind != Kind.CHAR && k.kind != Kind.SPACE
        // shift on (for a letter, or locked): the tertiary color
        val shiftOn = k.kind == Kind.SHIFT && shift != Shift.OFF
        val bg = when {
            k.kind == Kind.ENTER -> pal.pressed
            shiftOn -> pal.letters
            fn -> pal.diagonal
            else -> pal.bloomKey
        }
        val fg = when {
            k.kind == Kind.ENTER -> pal.onPressed
            shiftOn -> pal.onLetters
            fn -> pal.onDiagonal
            else -> pal.onBloomKey
        }
        // shapes: ?123 or ABC a pill (with the card's corner), ↵ a bold rounded square, the other
        // function keys rounder than the letters; a press rounds any of them into a pill
        val page = k === rows.lastOrNull()?.firstOrNull()
        val rad = when {
            down -> min(r.width(), r.height()) / 2
            page -> r.height() / 2
            k.kind == Kind.ENTER -> r.height() * ENTER_ROUNDNESS
            fn -> min(r.height() / 2, keyRadius * FN_ROUNDNESS)
            else -> keyRadius
        }
        // while swiping, the comma is the apostrophe: a function key's tone, as ⇧ and ⌫ (no bright accent)
        val swipeKey = k === apostropheKey() && touches.values.any { it.swiping }
        val colors = when {
            !down && swipeKey -> keyColors(pal, pal.diagonal, pal.onDiagonal)
            !down -> keyColors(pal, bg, fg)
            // the apostrophe a swipe dipped into: pressed as a function key is; a letter, the press's own color
            k === apostropheKey() -> keyColors(pal, ColorUtils.blendARGB(pal.diagonal, pal.onDiagonal, 0.16f), pal.onDiagonal)
            k.kind == Kind.CHAR -> keyColors(pal, pal.pressed, pal.onPressed)
            else -> keyColors(pal, ColorUtils.blendARGB(bg, fg, 0.16f), fg)
        }
        val tr = travel
        val fillNow = if (tr >= 0f) ColorUtils.blendARGB(morph?.fromFill ?: colors.fill, colors.fill, tr) else colors.fill
        val inkNow = if (tr >= 0f) ColorUtils.blendARGB(morph?.fromInk ?: colors.ink, colors.ink, tr) else colors.ink
        val radNow = if (tr >= 0f) r.height() / 2 + (rad - r.height() / 2) * tr else rad
        val saved = canvas.save()
        val went = if (down) null else letGo[k]
        if (went != null) {
            // from the pressed size back to rest on the fast spatial spring: a small dip under, then still
            val t = (android.os.SystemClock.uptimeMillis() - went) / SETTLE_MS.toFloat()
            val left = 1f - backOut(t.coerceIn(0f, 1f))
            val grow = (if (k.kind == Kind.SPACE) 0.02f else PRESS_GROW) * left
            canvas.scale(1f + grow, 1f + grow, r.centerX(), r.centerY())
        }
        if (down) {
            val sx = if (k.kind == Kind.SPACE) 1.02f else 1f + PRESS_GROW
            val sy = if (k.kind == Kind.SPACE) 0.94f else sx
            canvas.scale(sx, sy, r.centerX(), r.centerY())
            val shadowOffset = host.dp(3f)
            fill.color = alpha(Color.BLACK, al * if (pal.dark) 0.20f else 0.06f)
            canvas.drawRoundRect(r.left, r.top + shadowOffset, r.right, r.bottom + shadowOffset, rad, rad, fill)
        }
        fill.color = alpha(fillNow, al)
        canvas.drawRoundRect(r, radNow, radNow, fill)
        if (texture.active) texture.draw(canvas, k, r, radNow, null, inkNow, down, android.os.SystemClock.uptimeMillis(), host.dp(1f), al)
        try { drawKeyFace(canvas, al * travelFace, k, inkNow, colors.hint) } finally { canvas.restoreToCount(saved) }
    }

    /** Where the ‽'s dot starts, above the baseline (negative), at [label]'s size: its lowest-starting outline. Null if the font has no outlines to read. */
    private var dotTopAt: Pair<Float, Float?>? = null
    private fun interrobangDotTop(): Float? {
        val size = label.textSize
        dotTopAt?.takeIf { it.first == size }?.let { return it.second }
        val top = runCatching {
            val glyph = Path().also { label.getTextPath("‽", 0, 1, 0f, 0f, it) }
            val measure = android.graphics.PathMeasure(glyph, false)
            val bounds = RectF()
            var lowest: Float? = null
            var outlines = 0
            do {
                if (measure.length <= 0f) continue
                val piece = Path()
                measure.getSegment(0f, measure.length, piece, true)
                piece.computeBounds(bounds, true)
                outlines++
                if (lowest == null || bounds.top > lowest) lowest = bounds.top
            } while (measure.nextContour())
            // one outline only: no separate dot to pick out
            lowest?.takeIf { outlines > 1 && it < 0f }?.let { it - host.dp(0.5f) }
        }.getOrNull()
        dotTopAt = size to top
        return top
    }

    private fun drawKeyFace(canvas: Canvas, al: Float, k: Key, fgNow: Int, hint: Int) {
        val r = k.rect
        val c = alpha(fgNow, al)
        when (k.kind) {
            // while swiping, the comma is the apostrophe, and says so, at a letter's size, set by its
            // own middle (an apostrophe sits high on its line)
            Kind.CHAR -> if (k === apostropheKey() && touches.values.any { it.swiping }) {
                label.textSize = host.dp(22f)
                label.color = c
                label.getTextBounds("'", 0, 1, bounds)
                canvas.drawText("'", r.centerX(), r.centerY() - bounds.exactCenterY(), label)
            } else {
                // the period on the letters says what repeat taps go round (. ! ?): an interrobang, faded
                // behind its own dot, which is the period and stays at full strength
                val interrobang = k.label == "." && page == Page.LETTERS
                val s = if (interrobang) "‽" else if (upper) k.label.uppercase() else k.label
                label.textSize = host.dp(if (s.length > 1) 15f else 22f)
                // capitals sit a little lower when that's what lets their row keep its hints
                val drop = if (page == Page.LETTERS && k.label.length == 1 && k.label[0] in 'a'..'z') hintDrop(r, rowLetters(k)) ?: 0f else 0f
                val baseline = r.centerY() - (label.ascent() + label.descent()) / 2 + drop
                val dotTop = if (interrobang) interrobangDotTop() else null
                if (dotTop == null) {
                    label.color = c
                    canvas.drawText(s, r.centerX(), baseline, label)
                } else {
                    label.color = alpha(fgNow, al * INTERROBANG_FADE)
                    canvas.drawText(s, r.centerX(), baseline, label)
                    label.color = c
                    canvas.save()
                    canvas.clipRect(r.left, baseline + dotTop, r.right, r.bottom)
                    canvas.drawText(s, r.centerX(), baseline, label)
                    canvas.restore()
                }
                // Hints for the comma's actions and the period's ellipsis.
                if (isLetterComma(k)) {
                    fill.color = alpha(hint, al)
                    val x = r.right - host.dp(HINT_IN_DP)
                    val y = r.top + host.dp(HINT_DOWN_DP - 3f)
                    for (i in -1..1) canvas.drawCircle(x, y + i * host.dp(2.4f), host.dp(0.8f), fill)
                } else if (k.label == "." && ACCENTS["."] == "…") {
                    label.textSize = host.dp(HINT_TEXT_DP)
                    label.color = alpha(hint, al)
                    canvas.drawText("…", r.right - host.dp(HINT_IN_DP) - host.dp(1f), r.top + host.dp(HINT_DOWN_DP), label)
                }
                // the hold's second thing (/ ~ ` on q r t; a vowel's accents)
                val base = k.label.lowercase()
                val corner = if (page != Page.LETTERS) null else CORNER_SUBS[base] ?: ACCENT_HINTS[base]?.let { if (upper) it.uppercase() else it }
                if ((k.sub.isNotEmpty() || corner != null) && hintsFit(r, rowLetters(k))) {
                    label.textSize = host.dp(HINT_TEXT_DP)
                    label.color = alpha(hint, al)
                    if (k.sub.isNotEmpty()) {
                        canvas.drawText(k.sub, r.right - host.dp(HINT_IN_DP), r.top + host.dp(HINT_DOWN_DP), label)
                        // fainter, in the other corner
                        if (corner != null) {
                            label.color = alpha(hint, al * CORNER_HINT_ALPHA)
                            canvas.drawText(corner, r.left + host.dp(HINT_IN_DP), r.top + host.dp(HINT_DOWN_DP), label)
                        }
                    } else if (corner != null) {
                        // no digit (the number row is up): the second thing takes the hint's corner
                        canvas.drawText(corner, r.right - host.dp(HINT_IN_DP), r.top + host.dp(HINT_DOWN_DP), label)
                    }
                }
            }
            Kind.PAGE -> {
                label.textSize = host.dp(15f)
                label.color = c
                label.typeface = AppFont.bold()
                canvas.drawText(k.label, r.centerX(), r.centerY() - (label.ascent() + label.descent()) / 2, label)
                label.typeface = AppFont.regular()
            }
            // on the number pad space is a key among keys, so it says what it is: ␣
            Kind.SPACE -> if (page == Page.PAD) {
                fill.color = c
                val w = host.dp(11f); val h = host.dp(5f); val t = host.dp(2f); val y = r.centerY() + host.dp(3f)
                canvas.drawRect(r.centerX() - w, y - t, r.centerX() + w, y, fill)
                canvas.drawRect(r.centerX() - w, y - h, r.centerX() - w + t, y, fill)
                canvas.drawRect(r.centerX() + w - t, y - h, r.centerX() + w, y, fill)
            }
            Kind.SHIFT -> drawShift(canvas, r.centerX(), r.centerY(), c)
            Kind.BACK -> { fill.color = c; Icons.draw(canvas, Icons.Glyph.BACKSPACE, r.centerX(), r.centerY(), host.dp(24f), fill) }
            Kind.ENTER -> drawEnter(canvas, r.centerX(), r.centerY(), c)
            Kind.MENU -> {
                fill.color = c
                for (i in -1..1) canvas.drawCircle(r.centerX(), r.centerY() + i * host.dp(6f), host.dp(2f), fill)
            }
            Kind.HAND_FULL -> drawFullWidth(canvas, r.centerX(), r.centerY(), c)
            Kind.HAND_MOVE -> drawMove(canvas, r.centerX(), r.centerY(), c, if (hand == Hand.LEFT) 1f else -1f)
            Kind.SPACER, Kind.EMOJI_TAB -> Unit
        }
    }

    /**
     * [c] turned magenta: the same lightness and colorfulness, at [APOSTROPHE_HUE_OF]'s hue, so the
     * apostrophe key is the keyboard's own tones in pink (its function-key tone, its press's tone).
     */
    private fun magenta(c: Int): Int = magentaCache.getOrPut(c) {
        val lab = Palette.Lab.of(c)
        ColorUtils.setAlphaComponent(Palette.Lab.color(lab.l, lab.c, magentaHue), Color.alpha(c))
    }
    private val magentaHue by lazy { Palette.Lab.of(APOSTROPHE_HUE_OF).h }
    private val magentaCache = HashMap<Int, Int>()

    /** How far a row's letters are lowered for its hints (null: no hints), cached for its letters, a key size and case. */
    private val hintDropCache = HashMap<Triple<String, Pair<Float, Float>, Boolean>, Float?>()

    /** The letters of [k]'s row, for [hintsFit]. */
    private fun rowLetters(k: Key): String = when (k.label) {
        in "qwertyuiop" -> "qwertyuiop"
        in "asdfghjkl" -> "asdfghjkl"
        else -> "zxcvbnm"
    }

    /**
     * Whether a row's hints (the top row's numbers, the symbols below) have room in their corner
     * beside its [letters], on keys like [r]: on narrow keys (a floating or one-handed keyboard) they'd
     * run into them, so none are drawn; capitals (taller) are lowered a little to make room ([hintDrop]).
     * Decided for the whole row, so it doesn't show hints on some keys and not others.
     */
    private fun hintsFit(r: RectF, letters: String): Boolean = hintDrop(r, letters) != null

    /**
     * How far [letters] are lowered on keys like [r] so their hints fit: 0 when they already do (lower
     * case, as a rule), a few dp for capitals, which reach up into the hint's corner; null when even
     * lowered (as far as [HINT_MAX_DROP] of the key) they'd still meet the hints, and none are drawn.
     */
    private fun hintDrop(r: RectF, letters: String): Float? {
        val at = Triple(letters, r.width() to r.height(), upper)
        if (at in hintDropCache) return hintDropCache[at]
        if (hintDropCache.size > 32) hintDropCache.clear()
        val size = label.textSize
        val b = android.graphics.Rect()
        label.textSize = host.dp(22f)
        val baseline = r.centerY() - (label.ascent() + label.descent()) / 2
        var glyphRight = 0f
        var glyphTop = Float.MAX_VALUE
        for (c in letters) {
            val s = if (upper) c.uppercase() else c.toString()
            label.getTextBounds(s, 0, 1, b)
            glyphRight = max(glyphRight, r.centerX() + label.measureText(s) / 2)
            glyphTop = min(glyphTop, baseline + b.top)
        }
        label.textSize = host.dp(HINT_TEXT_DP)
        val hintLeft = r.right - host.dp(HINT_IN_DP) - label.measureText("0") / 2
        val hintBottom = r.top + host.dp(HINT_DOWN_DP) + host.dp(1f)
        label.textSize = size
        val drop = when {
            glyphRight + host.dp(1f) <= hintLeft || glyphTop >= hintBottom -> 0f
            upper && hintBottom - glyphTop <= r.height() * HINT_MAX_DROP -> hintBottom - glyphTop
            else -> null
        }
        hintDropCache[at] = drop
        return drop
    }

    /** Full width: two corners pulling apart. */
    private fun drawFullWidth(canvas: Canvas, cx: Float, cy: Float, c: Int) {
        val s = host.dp(1f)
        stroke.color = c
        stroke.strokeWidth = 1.9f * s
        path.reset()
        // as the menu's Full-width keyboard draws it: out to the top right and the bottom left
        path.moveTo(cx + 2 * s, cy - 8 * s); path.lineTo(cx + 8 * s, cy - 8 * s); path.lineTo(cx + 8 * s, cy - 2 * s)
        path.moveTo(cx + 8 * s, cy - 8 * s); path.lineTo(cx + 2.5f * s, cy - 2.5f * s)
        path.moveTo(cx - 8 * s, cy + 2 * s); path.lineTo(cx - 8 * s, cy + 8 * s); path.lineTo(cx - 2 * s, cy + 8 * s)
        path.moveTo(cx - 8 * s, cy + 8 * s); path.lineTo(cx - 2.5f * s, cy + 2.5f * s)
        canvas.drawPath(path, stroke)
    }

    /** Over to the other side: a chevron pointing where the keys will go ([dir]: 1 right, -1 left). */
    private fun drawMove(canvas: Canvas, cx: Float, cy: Float, c: Int, dir: Float) {
        val s = host.dp(1f)
        stroke.color = c
        stroke.strokeWidth = 2.2f * s
        path.reset()
        path.moveTo(cx - 3 * s * dir, cy - 7 * s); path.lineTo(cx + 4 * s * dir, cy); path.lineTo(cx - 3 * s * dir, cy + 7 * s)
        canvas.drawPath(path, stroke)
    }

    /** The swipe's trail: the last stretch of the path, fading and thinning toward its start. */
    private fun drawTrail(canvas: Canvas, pal: Palette, al: Float, t: Touch) {
        val pts = t.path.takeLast(TRAIL_POINTS)
        if (pts.size < 2) return
        // solid colors blended toward the card, not transparency: overlapping joints would show as dots
        val card = cardColor(pal)
        for (i in 1 until pts.size) {
            val f = i.toFloat() / (pts.size - 1)
            stroke.strokeWidth = host.dp(2f + 5f * f)
            stroke.color = alpha(ColorUtils.blendARGB(card, pal.pressed, 0.2f + 0.65f * f), al)
            canvas.drawLine(pts[i - 1].first, pts[i - 1].second, pts[i].first, pts[i].second, stroke)
        }
    }

    private fun drawShift(canvas: Canvas, cx: Float, cy: Float, c: Int) {
        val s = host.dp(1f)
        path.reset()
        path.moveTo(cx, cy - 8 * s); path.lineTo(cx - 8 * s, cy + 0.5f * s); path.lineTo(cx - 3.5f * s, cy + 0.5f * s)
        path.lineTo(cx - 3.5f * s, cy + 7 * s); path.lineTo(cx + 3.5f * s, cy + 7 * s); path.lineTo(cx + 3.5f * s, cy + 0.5f * s)
        path.lineTo(cx + 8 * s, cy + 0.5f * s); path.close()
        if (upper) { fill.color = c; canvas.drawPath(path, fill) }
        stroke.color = c
        stroke.strokeWidth = 1.8f * s
        canvas.drawPath(path, stroke)
        if (shift == Shift.LOCK) { stroke.strokeWidth = 2f * s; canvas.drawLine(cx - 4.5f * s, cy + 10.5f * s, cx + 4.5f * s, cy + 10.5f * s, stroke) }
    }

    private fun drawEnter(canvas: Canvas, cx: Float, cy: Float, c: Int) {
        val s = host.dp(1f)
        stroke.color = c
        stroke.strokeWidth = 2f * s
        path.reset()
        when (enterAction) {
            EditorInfo.IME_ACTION_SEND -> { fill.color = c; Icons.draw(canvas, Icons.Glyph.SEND, cx, cy, 22 * s, fill); return }
            EditorInfo.IME_ACTION_SEARCH -> {
                canvas.drawCircle(cx - 1.5f * s, cy - 1.5f * s, 5.5f * s, stroke)
                canvas.drawLine(cx + 2.5f * s, cy + 2.5f * s, cx + 7f * s, cy + 7f * s, stroke)
                return
            }
            EditorInfo.IME_ACTION_GO, EditorInfo.IME_ACTION_NEXT -> {
                path.moveTo(cx - 7 * s, cy); path.lineTo(cx + 7 * s, cy); path.moveTo(cx + 2 * s, cy - 5 * s); path.lineTo(cx + 7 * s, cy); path.lineTo(cx + 2 * s, cy + 5 * s)
            }
            EditorInfo.IME_ACTION_DONE -> { path.moveTo(cx - 7 * s, cy); path.lineTo(cx - 2 * s, cy + 5 * s); path.lineTo(cx + 7 * s, cy - 5 * s) }
            else -> { path.moveTo(cx + 7 * s, cy - 7 * s); path.lineTo(cx + 7 * s, cy + 1 * s); path.lineTo(cx - 6 * s, cy + 1 * s); path.moveTo(cx - 2 * s, cy - 3 * s); path.lineTo(cx - 6 * s, cy + 1 * s); path.lineTo(cx - 2 * s, cy + 5 * s) }
        }
        canvas.drawPath(path, stroke)
    }

    private fun shadow(canvas: Canvas, r: RectF, rad: Float, al: Float) {
        for (i in 1..4) {
            fill.color = Color.argb((14 * al).toInt(), 0, 0, 0)
            val o = host.dp(i.toFloat())
            canvas.drawRoundRect(r.left - o, r.top - o + host.dp(2f), r.right + o, r.bottom + o + host.dp(2f), rad + o, rad + o, fill)
        }
    }

    private fun drawPreview(canvas: Canvas, pal: Palette, al: Float, k: Key) {
        val r = RectF(k.rect.left - host.dp(6f), k.rect.top - host.dp(6f) - host.dp(PREVIEW_DP), k.rect.right + host.dp(6f), k.rect.top - host.dp(6f))
        if (r.left < card.left) r.offset(card.left - r.left, 0f)
        if (r.right > card.right) r.offset(card.right - r.right, 0f)
        val rad = host.dp(14f)
        shadow(canvas, r, rad, al)
        fill.color = alpha(pal.bloomKey, al)
        canvas.drawRoundRect(r, rad, rad, fill)
        label.textSize = host.dp(30f)
        label.color = alpha(pal.onBloomKey, al)
        val s = if (upper) k.label.uppercase() else k.label
        canvas.drawText(s, r.centerX(), r.centerY() - (label.ascent() + label.descent()) / 2, label)
    }

    private fun drawChoices(canvas: Canvas, pal: Palette, al: Float, t: Touch) {
        if (isLetterComma(t.key)) { drawDpad(canvas, pal, al, t); return }
        val first = t.choiceRects.firstOrNull() ?: return
        val box = RectF(first.left, first.top, t.choiceRects.last().right, first.bottom).apply { inset(-host.dp(5f), -host.dp(5f)) }
        val rad = host.dp(16f)
        shadow(canvas, box, rad, al)
        fill.color = alpha(pal.bloomKey, al)
        canvas.drawRoundRect(box, rad, rad, fill)
        label.textSize = host.dp(22f)
        for ((i, ch) in (t.choices ?: return).withIndex()) {
            val r = t.choiceRects[i]
            if (i == t.hot) {
                fill.color = alpha(pal.pressed, al)
                canvas.drawRoundRect(r, host.dp(10f), host.dp(10f), fill)
            }
            label.color = alpha(if (i == t.hot) pal.onPressed else pal.onBloomKey, al)
            canvas.drawText(ch, r.centerX(), r.centerY() - (label.ascent() + label.descent()) / 2, label)
        }
    }

    /**
     * The comma hold's D-pad, as Material 3 Expressive draws one: two pills crossing (up from the
     * comma to the gear, across from the smiley to the comma, or on to Cycle), filleted where they
     * meet, so it reads as one rounded shape. The side pointed at gets a filled circle behind its icon.
     */
    private fun drawDpad(canvas: Canvas, pal: Palette, al: Float, t: Touch) {
        val choices = t.choices ?: return
        for (i in 1..4) {
            fill.color = Color.argb((14 * al).toInt(), 0, 0, 0)
            canvas.save()
            canvas.translate(0f, host.dp(2f))
            canvas.drawPath(dpadPath(t, host.dp(i.toFloat())) ?: return, fill)
            canvas.restore()
        }
        fill.color = alpha(pal.bloomKey, al)
        canvas.drawPath(dpadPath(t, 0f) ?: return, fill)
        for ((i, c) in choices.withIndex()) {
            val r = t.choiceRects.getOrNull(i) ?: continue
            val hot = i == t.hot
            if (hot) {
                fill.color = alpha(pal.pressed, al)
                canvas.drawCircle(r.centerX(), r.centerY(), r.width() / 2 - host.dp(DPAD_INSET_DP), fill)
            }
            fill.color = alpha(if (hot) pal.onPressed else pal.onBloomKey, al)
            Icons.draw(canvas, DPAD_GLYPHS.getValue(c), r.centerX(), r.centerY(), host.dp(24f), fill)
        }
    }

    private val dpad = Path()
    private val dpadArc = RectF()

    /** The D-pad's outline, grown by [o] all round (for the shadow). Null until it's laid out. */
    private fun dpadPath(t: Touch, o: Float): Path? {
        val choices = t.choices ?: return null
        val k = t.key ?: return null
        val gear = t.choiceRects.getOrNull(choices.indexOf(COMMA_SETTINGS)) ?: return null
        val left = t.choiceRects.getOrNull(choices.indexOf(COMMA_EMOJI))
        val right = t.choiceRects.getOrNull(choices.indexOf(COMMA_CYCLE))
        val s = gear.width()
        val cx = gear.centerX()
        val cy = k.rect.centerY()
        val r = s / 2 + o
        val xL = min(left?.left ?: (cx - s / 2), cx - s / 2) - o
        val xR = max(right?.right ?: (cx + s / 2), cx + s / 2) + o
        dpad.reset()
        dpad.addRoundRect(xL, cy - s / 2 - o, xR, cy + s / 2 + o, r, r, Path.Direction.CW)
        dpad.addRoundRect(cx - s / 2 - o, gear.top - o, cx + s / 2 + o, cy + s / 2 + o, r, r, Path.Direction.CW)
        // the fillets: where an arm's top edge meets the upright's side
        val f = host.dp(DPAD_FILLET_DP)
        val py = cy - s / 2 - o
        if (left != null && cx - s / 2 - o - xL > f + r) {
            val px = cx - s / 2 - o
            dpad.moveTo(px, py - f); dpad.lineTo(px, py); dpad.lineTo(px - f, py)
            dpadArc.set(px - 2 * f, py - 2 * f, px, py)
            dpad.arcTo(dpadArc, 90f, -90f); dpad.close()
        }
        if (right != null && xR - (cx + s / 2 + o) > f + r) {
            val px = cx + s / 2 + o
            dpad.moveTo(px, py - f); dpad.lineTo(px, py); dpad.lineTo(px + f, py)
            dpadArc.set(px, py - 2 * f, px + 2 * f, py)
            dpad.arcTo(dpadArc, 90f, 90f); dpad.close()
        }
        return dpad
    }

    @androidx.annotation.VisibleForTesting internal fun testKey(label: String): RectF? =
        rows.flatten().firstOrNull { it.label == label && it.kind != Kind.SPACER }?.rect
    @androidx.annotation.VisibleForTesting internal fun testRowLabels(): List<String> = rows.map { r -> r.filter { it.kind == Kind.CHAR }.joinToString("") { it.label } }
    /** How far [label]'s row is lowered to keep its corner hints (null: they're not drawn). */
    @androidx.annotation.VisibleForTesting internal fun testHintDrop(label: String): Float? =
        rows.flatten().first { it.kind == Kind.CHAR && it.label == label }.let { hintDrop(it.rect, rowLetters(it)) }
    @androidx.annotation.VisibleForTesting internal fun testKind(kind: Kind): RectF? = rows.flatten().firstOrNull { it.kind == kind }?.rect
    @androidx.annotation.VisibleForTesting internal val testVoiceButton get() = RectF(voiceButton)
    @androidx.annotation.VisibleForTesting internal val testCleanButton get() = RectF(cleanButton)
    @androidx.annotation.VisibleForTesting internal fun testSlot(i: Int): RectF = slots[i]
    @androidx.annotation.VisibleForTesting internal fun testQuickCell(i: Int): RectF = quickCell(i)
    @androidx.annotation.VisibleForTesting internal fun testEmojiSearch(): RectF = RectF(emojiSearch)
    @androidx.annotation.VisibleForTesting internal val testEmojiQuery get() = emojiQuery
    /** While searching: the ✕ and each found emoji's cell in the strip. */
    @androidx.annotation.VisibleForTesting internal fun testSearchStrip(): Pair<RectF, List<Pair<RectF, String>>> = searchLayout().let { it.second to it.third }
    @androidx.annotation.VisibleForTesting internal fun testHandKey(kind: Kind): RectF? = handKeys.firstOrNull { it.kind == kind }?.rect?.takeIf { hand != null }
    @androidx.annotation.VisibleForTesting internal val testHandle get() = RectF(handle)
    @androidx.annotation.VisibleForTesting internal val testCursorPad get() = RectF(cursorPad)
    @androidx.annotation.VisibleForTesting internal val testEmojiGrid get() = RectF(emojiGrid)
    /** Where emoji [text] is drawn now (view coordinates), if it's laid out. */
    @androidx.annotation.VisibleForTesting internal fun testEmoji(text: String): RectF? =
        emojiCells.firstOrNull { it.text == text }?.rect?.let { RectF(it).apply { offset(emojiGrid.left, emojiGrid.top - emojiScroll) } }
    @androidx.annotation.VisibleForTesting internal val testEmojiScroll get() = emojiScroll
    @androidx.annotation.VisibleForTesting internal fun testEmojiTab(id: String): RectF? = rows.flatten().firstOrNull { it.kind == Kind.EMOJI_TAB && it.label == id }?.rect
    /** Fires touch [id]'s hold now, as if it had been held long enough. */
    @androidx.annotation.VisibleForTesting internal fun testHoldNow(id: Int) { touches[id]?.let { host.cancel(it.hold); held(it) } }
    @androidx.annotation.VisibleForTesting internal fun testPadChip(i: Int) = RectF(padChips[i])
    @androidx.annotation.VisibleForTesting internal fun testChoices(id: Int): List<RectF>? = touches[id]?.choiceRects?.takeIf { touches[id]?.choices != null }

    companion object {
        private val EMPTY_RECT = RectF()
        private const val COMMA_EMOJI = "Emoji"
        private const val COMMA_SETTINGS = "Settings"
        private const val COMMA_CYCLE = "Cycle"
        /** The comma hold's D-pad: each choice's side of the key (x, y, a unit step), and its icon. */
        private val DPAD_DIRS = mapOf(COMMA_EMOJI to (-1f to 0f), COMMA_SETTINGS to (0f to -1f), COMMA_CYCLE to (1f to 0f))
        private val DPAD_GLYPHS = mapOf(COMMA_EMOJI to Icons.Glyph.MOOD, COMMA_SETTINGS to Icons.Glyph.SETTINGS, COMMA_CYCLE to Icons.Glyph.CYCLE)
        /** A D-pad bubble's size, and how far the finger slides before a side is picked. */
        private const val DPAD_DP = 52f
        private const val DPAD_DEAD_DP = 14f
        /** How round the D-pad is where its arms meet, and how far a lit side's circle sits inside its arm. */
        private const val DPAD_FILLET_DP = 14f
        private const val DPAD_INSET_DP = 5f
        /** Typed on a symbol page, these go back to the letters. */
        private val APOSTROPHES = setOf("'", "\u2019")
        /** A morph's new keys: the nearest to ABC start at this point of it, the farthest this much later. */
        const val MORPH_DELAY_MIN = 0.03f
        const val MORPH_DELAY_SPREAD = 0.15f
        /** Rows count this much more than columns in how far a key is from ABC (the ripple goes up). */
        const val MORPH_Y_WEIGHT = 1.4f
        /** The number pad's digit keys, against the side columns' 1 (and ⌫, ␣, ↵'s [PAD_SIDE_FLEX]), so the columns line up. */
        const val PAD_DIGIT_FLEX = 1.5f
        const val PAD_SIDE_FLEX = 1.3f

        /**
         * The six characters around a number pad's digits, in order: left of 1, 4, 7; right of 7..9;
         * either side of 0. A number gets signs and separators, a phone number its dialing marks, a
         * date or time its separators.
         */
        fun padExtras(pad: Pad): String = when (pad) {
            Pad.NUMBER -> "-+,.%="
            Pad.PHONE -> "+*#-()"
            Pad.DATETIME -> "/-:.,+"
        }

        /** The number pad a field wants, from its input type (null: a text field, letters first). */
        fun padFor(inputType: Int): Pad? = when (inputType and android.text.InputType.TYPE_MASK_CLASS) {
            android.text.InputType.TYPE_CLASS_NUMBER -> Pad.NUMBER
            android.text.InputType.TYPE_CLASS_PHONE -> Pad.PHONE
            android.text.InputType.TYPE_CLASS_DATETIME -> Pad.DATETIME
            else -> null
        }

        /** The keyboard's height above the bar (the handle, suggestions and three rows), and the grip's range. */
        const val DEFAULT_HEIGHT_DP = 234f
        const val MIN_HEIGHT_DP = 170f
        const val MAX_HEIGHT_DP = 330f
        /** The handle held this long without moving this far turns into the grip. */
        const val HANDLE_HOLD_MS = 400L
        const val HANDLE_SLOP_DP = 8f
        /** The grip catches at the default height within this much. */
        const val HEIGHT_DETENT_DP = 6f
        const val GRIP_W_DP = 116f
        const val GRIP_H_DP = 18f

        /** Where the grip, started at [h0] and dragged up by [dyDp], puts the keyboard: whole dp, in [range], caught at the default. */
        fun gripHeight(h0: Float, dyDp: Float, range: ClosedFloatingPointRange<Float>): Float {
            val h = Math.round(h0 + dyDp).toFloat()
            val caught = if (abs(h - DEFAULT_HEIGHT_DP) < HEIGHT_DETENT_DP) DEFAULT_HEIGHT_DP else h
            return caught.coerceIn(range)
        }

        /** The height as the grip and the settings show it: "Default", or a share of the default. */
        fun gripLabel(h: Float): String = if (Math.round(h) == Math.round(DEFAULT_HEIGHT_DP)) "Default" else "${Math.round(h / DEFAULT_HEIGHT_DP * 100)}%"

        /** One-handed, the keys take this share of the panel's width, at most this much, leaving at least this much room. */
        const val ONE_HAND_SHARE = 0.8f
        const val ONE_HAND_MAX_DP = 340f
        const val ONE_HAND_ROOM_DP = 60f
        /** The one-handed keys' width, and their gap from the letters (they're centered in a narrow room). */
        const val HAND_KEY_DP = 52f
        const val HAND_KEY_GAP_DP = 12f

        /** How wide the keys are one-handed, in a panel [inner] wide (inside its margins); [dp] is one dp. */
        fun oneHandWidth(inner: Float, dp: Float): Float = min(min(inner * ONE_HAND_SHARE, ONE_HAND_MAX_DP * dp), inner - ONE_HAND_ROOM_DP * dp)

        const val HANDLE_DP = 18f
        /** The handle pulled this far down and let go closes the keyboard... */
        const val PULL_CLOSE_DP = 56f
        /** ...or a flick down: this far, at least this fast. */
        const val PULL_FLICK_MIN_DP = 16f
        const val PULL_FLICK_DP_PER_MS = 0.5f
        const val STRIP_DP = 40f
        const val LABELED_STRIP_DP = 58f
        const val LABELED_CHIP_DP = 156f
        const val LABELED_CHIP_MAX_DP = 200f
        const val PASSWORDS_BUTTON_DP = 76f
        const val KEY_GAP_DP = 5f
        const val ROW_GAP_DP = 8f
        /** The letters page's extra room under its last letter row (z–m), over Space. */
        const val LETTER_ROW_EXTRA_GAP_DP = 6f
        /** The room between the strip and the top row, and under the bottom row. */
        const val KEYS_TOP_DP = 4f
        const val KEYS_BOTTOM_DP = 8f

        /** voicebar-abm: the number row's keys, as Gboard's (1 to 9, then 0). */
        const val NUMBER_ROW = "1234567890"
        /** ?123's extra row when the number row holds its digits: the brackets and signs from =\< most used. */
        const val NUMBERS_EXTRA_ROW = "%=<>[]{}|\\"
        /** A digit held (the number row, or ?123's): Gboard's superscript, then the fractions it starts. */
        val DIGIT_HOLDS = mapOf(
            "1" to "¹½⅓¼⅛", "2" to "²⅔", "3" to "³¾⅜", "4" to "⁴⅘", "5" to "⁵⅝",
            "6" to "⁶", "7" to "⁷⅞", "8" to "⁸", "9" to "⁹", "0" to "⁰ⁿ∅",
        )
        /** The number row's keys, as a share of a letter key's height (a bit shorter, as Ryder asked). */
        const val NUMBER_ROW_HEIGHT = 0.8f
        /**
         * How much faster the panel grows than its set height with the number row on: the band is
         * [NUMBER_ROW_HEIGHT] of a quarter of the letters' room plus a constant ([numberRowBand]).
         */
        const val NUMBER_ROW_GROWTH = 1f + NUMBER_ROW_HEIGHT / 4

        /**
         * The number row's band (a [NUMBER_ROW_HEIGHT] letter row and the gap under it) for four rows that fill [room]
         * (from under the strip to over the panel's bottom margin) without it, given the gap between
         * rows and the extra room over the bottom row. Laid out as [layout] does: the bottom row an
         * even share, the three over it the rest.
         */
        fun numberRowBand(room: Float, gap: Float, extra: Float): Float {
            val bottomRow = (room - 3 * gap) / 4
            return NUMBER_ROW_HEIGHT * (room - bottomRow - 3 * gap - extra) / 3 + gap
        }
        /** The room four rows had, from [room] with [numberRowBand] added on (its inverse). */
        fun roomWithoutNumberRow(room: Float, gap: Float, extra: Float): Float =
            (room - gap * (1 - 3 * NUMBER_ROW_HEIGHT / 4) + NUMBER_ROW_HEIGHT * extra / 3) / NUMBER_ROW_GROWTH
        /**
         * How much taller (dp) the panel gets with the number row on, for a panel [cardDp] tall
         * without it: the band, so the letters keep the size they had.
         */
        fun numberRowExtraDp(cardDp: Float): Float = numberRowBand(
            cardDp - HANDLE_DP - STRIP_DP - KEYS_TOP_DP - KEYS_BOTTOM_DP, ROW_GAP_DP, LETTER_ROW_EXTRA_GAP_DP).coerceAtLeast(0f)
        /** The suggestion strip's rules between its cells: 1 dp, this far in from its top and bottom. */
        const val STRIP_RULE_INSET_DP = 10f
        /** A held suggestion cell's light: inset from the cell, its corners, and its strength. */
        const val STRIP_PRESS_INSET_DP = 3f
        const val STRIP_PRESS_RADIUS_DP = 10f
        const val STRIP_PRESS_ALPHA = 0.12f
        /** The emoji panel's search bar's height; while searching, the search's width in the strip, each found emoji's cell, how many are looked for, and the longest search. */
        const val EMOJI_SEARCH_DP = 42f
        const val EMOJI_SEARCH_PILL_DP = 170f
        const val EMOJI_SEARCH_CELL_DP = 40f
        const val EMOJI_SEARCH_RESULTS = 24
        const val EMOJI_QUERY_MAX = 40
        /**
         * A key's corner radius for a keyboard [widthDp] wide, as Gboard picks it (its default theme's
         * style sheets): 6 dp on a narrow phone keyboard, 8 on most phones, 10 on a foldable's or small
         * tablet's, 12 on the widest. Rounder corners on small keys make them look like pebbles.
         */
        fun keyRadiusDp(widthDp: Float) = when {
            widthDp < 400f -> 6f
            widthDp < 600f -> 8f
            widthDp < 768f -> 10f
            else -> 12f
        }
        const val PREVIEW_DP = 56f
        /** How much a pressed key grows. */
        const val PRESS_GROW = 0.08f
        /** How long a key takes to spring back to size when let go (only with the keys' touch effects on). */
        const val SETTLE_MS = 260L
        /** ↵'s corners as a share of its height: a rounded square, not a pill. */
        const val ENTER_ROUNDNESS = 0.32f
        /** Function keys' corners, against the letters'. */
        const val FN_ROUNDNESS = 1.75f
        /** The offer's ✕, at the strip's start. */
        const val OFFER_NO_DP = 44f
        private const val OFFER_YES = -2
        private const val OFFER_NO = -3
        /** The top row's number hints: their size, how strong, and how far in from the key's top right. */
        const val HINT_TEXT_DP = 9f
        const val HINT_ALPHA = 0.45f
        const val HINT_IN_DP = 5f
        const val HINT_DOWN_DP = 11f
        const val CHOICE_W_DP = 36f
        val HOLD_MS get() = T.tapHoldMs.v.toLong()
        const val REPEAT_START_MS = 400L
        const val REPEAT_MS = 50L
        const val DOUBLE_TAP_MS = 300L
        const val SLIDE_START_DP = 12f
        const val SLIDE_STEP_DP = 9f
        /** A move right on Space this far, lifted this soon after coming down, is a flick: the next word. */
        const val FLICK_DP = 28f
        const val FLICK_MS = 300L
        /** At most this much of Space's upper edge favors the letter directly above it. */
        val SPACE_TOP_GUARD_DP get() = T.tapSpaceTopGuardDp.v
        /** The apostrophe's magenta: the hue the keyboard's blues are turned to for it (a Material pink-magenta). */
        val APOSTROPHE_HUE_OF = Color.rgb(0xB0, 0x27, 0x7F)
        /** The emoji panel's recents tab and group; each tab's share of the bottom row. */
        const val RECENT_TAB = "recent"
        const val EMOJI_TAB_FLEX = 0.62f
        /** The grid: at least this many columns, cells about this wide, headings this tall, emoji this share of a cell. */
        const val EMOJI_MIN_COLUMNS = 8
        const val EMOJI_CELL_DP = 46f
        const val EMOJI_HEADING_DP = 26f
        const val EMOJI_SIZE = 0.6f
        /** A tone choice's width; a finger this far off where it came down is scrolling. */
        const val EMOJI_CHOICE_DP = 46f
        const val EMOJI_SLOP_DP = 8f
        /** A flick of the grid: at least this fast, easing by this much a frame, stopping below this. */
        const val FLING_START_DP_PER_MS = 0.3f
        const val FLING_EASE = 0.95f
        const val FLING_STOP_DP_PER_MS = 0.02f
        /** ⇧'s and ⌫'s edges that belong to the letters: the top share of their height, the inner share of their width. */
        val FN_EDGE_TOP get() = T.tapFnEdgeTop.v
        val FN_EDGE_SIDE get() = T.tapFnEdgeSide.v
        /** Space held this long without moving opens the cursor pad. */
        val SPACE_HOLD_MS get() = T.tapSpaceHoldMs.v.toLong()
        /** The cleanup key's width, and the dead gap between it and the microphone (a tap there does nothing). */
        const val CLEAN_DP = 44f
        const val CLEAN_GAP_DP = 20f
        /** The smaller dead gap between the cleanup key and the suggestions. */
        const val CLEAN_STRIP_GAP_DP = 8f
        /** The cursor pad, as the voice bar's: held still this long it selects; a column and a line per this far. */
        const val PAD_HOLD_MS = 350L
        const val PAD_COL_DP = 8f
        const val PAD_LINE_DP = 22f
        const val CHIP_DISABLED_ALPHA = 0.38f
        /** A swipe in the comma key counts as the apostrophe below this share of its height (its top edge doesn't). */
        const val APOSTROPHE_TOP_EDGE = 0.2f
        /** At most this share of a key's height that capitals are lowered by to keep their row's hints. */
        const val HINT_MAX_DROP = 0.14f
        /** The straight way into and out of the apostrophe key: points this many letter widths from the line. */
        const val DETOUR_TOLERANCE_KEYS = 0.35f
        /** A finger this many key widths from where it came down, on the letters, is swiping. */
        val SWIPE_START_KEYS get() = T.swipeStartKeys.v
        /** How far (in key widths) a letter's finger has to slide before the key under it takes over. */
        val ROLL_KEYS get() = T.tapRollKeys.v
        /** A tap within this much of a letter's width (and height) from its middle is always that letter. */
        val TAP_CORE get() = T.tapCore.v
        /** Space keeps this much either side of the middle of its height; only its upper edge is weighed against the letters. */
        val SPACE_CORE get() = T.tapSpaceCore.v
        /** Letters whose edge is within this many key widths of a tap are weighed for it. */
        val TAP_REACH_KEYS get() = T.tapReach.v
        /** The spread of taps aimed at a key, as a fraction of its width (and height). */
        val TAP_SIGMA get() = T.tapSpread.v
        /** How much the next letter's odds count against where the tap landed. */
        val TAP_LANGUAGE get() = T.tapLanguage.v
        /** The share of the odds spread evenly over every letter. */
        val TAP_FLOOR get() = T.tapFloor.v
        /** How much of a swipe's path its trail shows. */
        const val TRAIL_POINTS = 40

        /** Held keys: the number or symbol hinted on the key first (as Gboard's), then the accents. */
        /** On the letters, a hold's second symbol, after the digit: / on q, ~ on r, ` on t, ° on p. */
        val CORNER_SUBS = mapOf("q" to "/", "r" to "~", "t" to "`", "p" to "°")
        /** A vowel's corner hint that a hold has its accents. */
        val ACCENT_HINTS = mapOf("a" to "á", "e" to "é", "i" to "í", "o" to "ó", "u" to "ú")
        /** The corner hints against the digit's. */
        const val CORNER_HINT_ALPHA = 0.6f
        /** The period key's ‽ against its dot (the period itself, at full strength). */
        const val INTERROBANG_FADE = 0.2f
        val ACCENTS = mapOf(
            "a" to "àáâäæãåā", "c" to "çćč", "e" to "èéêëēęė", "i" to "îïíīįì", "n" to "ñń", "o" to "ôöòóœøōõ",
            "s" to "ßśš", "u" to "ûüùúū", "y" to "ÿý", "z" to "žźż", "l" to "ł", "d" to "ð", "g" to "ğ",
            // the period's other marks are on letters' holds, and repeat taps cycle . ! ?: its hold is the ellipsis
            "." to "…", "," to ";:'\"", "-" to "–—_", "?" to "¿", "!" to "¡", "$" to "€£¥¢", "'" to "‘’", "\"" to "“”«»",
        )
    }
}
