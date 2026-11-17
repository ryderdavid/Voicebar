# Design

## Context

- Taps: `PopKeys.tapKey` already weighs letters by position and next-letter odds (`letterOdds`, from `WordSuggester.nextLetters`) outside a protected core (`TAP_CORE`). Space is never weighed; a geometric strip at space's top edge (`letterAboveSpace`) hands low taps to the letter above.
- Corrections: while a word is typed, `VoicebarService.previewCorrection` works out a fix (KeyFixes, then the single-slip `WordSuggester.correct`, then a background expanded/model pass) and shows it in the strip's center with a highlight; a space puts in the fix only if it is the shown center. `lastFix` (typed → fixed) lets ⌫ undo by checking the text before the cursor ends with `fixed + " "`.
- Typing check: `scheduleSemanticCheck` fires 150 ms after a sentence boundary, else after `TypingCleanup.IDLE_MS` (2 s) idle; `checkTypingContext` picks a complete segment or, when idle, an incomplete one. `CloudTypingSentenceModel` calls Opus 5.5, adaptive thinking, effort high.
- Word data: `PrefixIndex` holds cumulative weight by sorted word, so the mass of words with a prefix is two binary searches.

## Goals / Non-Goals

**Goals:**
- Make the space/letter border move with context, cheaply, on the main thread.
- Reuse the existing preview → space → ⌫ path for splits and joins, so they look and undo like every other correction.

**Non-Goals:**
- A full space-aware decoder over the whole sentence; touch-offset learning.

## Decisions

1. **Word-end odds from the prefix index.** `pEnd(prefix) = w(prefix as a word) / mass(words starting with prefix)`, with the user's own words added as `nextLetters` does. Computed alongside `nextLetters` in `updateKeys` and passed as `keySpaceOdds: Float?` (null with no word typed, a swiped word, or a field without suggestions). Alternative: ask the word model for P(space). Rejected: a native call per keystroke, and the dictionary answers the in-word case, which is where the errors are.

2. **Space joins the weighing only in the border band.** A touch is in the band when it lies within space's horizontal span and between the bottom-row letters' protected core and space's protected core (space keeps the middle of its height, `SPACE_CORE`). Candidates are the bottom-row letters within reach and space. Scores use the existing form `-½(dx²+dy²) + TAP_LANGUAGE·ln p`, with dx = 0 for space inside its span, p(letter) = (1−pEnd)·odds(letter), p(space) = pEnd, and the same floor so nothing is ruled out. When `keySpaceOdds` is null the existing geometric rule (`letterAboveSpace`) stays. Alternative: shift the strip height by pEnd. Rejected: a second, ad hoc rule beside the one the letters already use.

3. **Splits are corrections.** `WordSuggester.splitSlip(word)` returns "left right" when the word is not known, both parts are listed (frequency ≥ `KNOWN_FREQ`, or the single words "a"/"i"), and the dropped letter is one of b n v c m; with no dropped letter, both parts need `SPLIT_FREQ` (common words) and length ≥ 2 (or "a"/"i"). Best by summed `lnWeight`, with `MARGIN` over the runner-up. In `previewCorrection` it is tried after the single-slip result (so "teh" stays "the"), including when the background pass reports. Case: the first part takes the word's case, "i" becomes "I".

4. **Joins replace two pieces.** `CorrectionPreview` gains `remove` (characters replaced; default the word's length) and `typed` (what ⌫ restores). After each plain tapped space the service records the text before the cursor (`lastBreak`). When the current context is `lastBreak + word`, the previous piece w1 and current piece w2 are tried as `w1+w2` and `w1+c+w2` (c in b n v c m); listed at `KNOWN_FREQ` or more, at least one piece not known, best by weight. A join is preferred to w2's single-slip fix when w1 is unknown; otherwise w2's own fix wins. Space puts in `fixed + " "` replacing `remove` characters, and `lastFix` holds (typed span → fixed), so the existing ⌫ undo restores "ig noring".

5. **Immediate check on an unknown word.** `scheduleSemanticCheck` treats "the last finished word is not known" like a boundary (150 ms) and sets a flag that lets `checkTypingContext` take the current incomplete segment without the idle wait. The flag clears when the check runs.

6. **Model choice by a small offline eval.** A JVM test harness (run by hand with an environment variable, never in the normal suite) sends ~25 fixed sentences with known mistakes to each candidate setting through the same request builder and parser, and records median and p90 time and the share of expected fixes made. Results go in `openspec/changes/space-slips/model-eval.md`; the chosen setting goes into `CloudTypingSentenceModel`.

## Risks / Trade-offs

- [A wrong split or join of a real word not in the list] → only unknown words are split, joins need a listed result and an unknown piece, ⌫ undoes and keeps the typed word afterwards.
- [Border weighing makes a deliberate space mid-word harder] → space keeps the middle of its height; only the upper edge is weighed.
- [More cloud requests from immediate checks] → only on unknown words, and the existing in-flight guard still allows one check at a time.
- [Building on uncommitted voicebar-ehp work] → no commit until that work is settled; tests run on the combined tree.
