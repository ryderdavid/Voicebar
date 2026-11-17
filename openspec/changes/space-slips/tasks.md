# Tasks

## 1. Space weighed with the word's end

- [x] 1.1 Add word-end odds (`PrefixIndex` exact mass, `WordSuggester.endOdds`), with unit tests: "ignor" near 0, "the" high, unknown prefix null
- [x] 1.2 Pass `keySpaceOdds` from the service through `KeyboardSurface`/`DockView` to `PopKeys` (null without a typed word, for a swipe, or without suggestions)
- [x] 1.3 Weigh space against the bottom-row letters in the border band in `PopKeys.tapKey`; PopKeysTest: border touch after "ignor"-like odds is n, after "the"-like odds is space, middles unchanged, no odds keeps the geometric rule

## 2. Space slips fixed on space

- [x] 2.1 `WordSuggester.splitSlip` with tests: thebtyped → the typed, thetyped → the typed, into/real words untouched, single-slip typos not split
- [x] 2.2 Use splits in the correction preview (after the single-slip fix, also when the background pass reports); SpaceTypingFlowTest: "thebtyped " → "the typed ", ⌫ → "thebtyped", autocorrect off → unchanged
- [x] 2.3 Joins: record the tapped space, extend the preview with replaced length and typed span; SpaceTypingFlowTest: "ig noring " → "ignoring ", "ig oring " → "ignoring ", "a part " unchanged, ⌫ restores "ig noring"

## 3. Typing check timing and model

- [x] 3.1 Start the check at once after an unknown finished word; test that an unknown word schedules the short wait and lets an incomplete segment through, and a known word keeps the idle wait
- [ ] 3.2 Model eval harness (opt-in by environment variable) over ~25 typed sentences with known mistakes; run Opus 5.5 high (today), Opus 5.5 low and Haiku 5.5; write times and catches to `model-eval.md`
- [ ] 3.3 Switch `CloudTypingSentenceModel` to the chosen setting; its tests pass

## 4. Check

- [x] 4.1 Full unit suite passes, release APK builds, README describes the new space behavior, `openspec validate space-slips` passes
