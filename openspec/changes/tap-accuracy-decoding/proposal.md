# Proposal

## Why

Ryder intended “The one you made was too tight” and saw “The ine you ma kde was too roght,” accompanied by irrelevant suggestions. In a bundled-lexicon probe with synthetic tap points, the local engine abstained on `ine` and offered completions such as “inevitable,” could not join `ma kde` into “made,” and preferred “right” even when expanded lookup included “tight.”

## What Changes

- Preserve the evidence behind each letter and typed boundary across a short, revision-bound window. Keep key centers predictable and preserve distinct taps during rollover.
- Rank bounded word and boundary repairs using the recorded touch evidence, lexical validity, and available left context. Retain plausible alternatives when confidence is insufficient for Space to accept a correction. Generate repairs from edit and layout rules.
- Bind displayed alternatives to their exact edit ranges. A strip tap can choose a competing word or replace both pieces of a broken word. Space uses the current, visible automatic decision.
- Measure the first divergent stage with a synthetic tap replay and opt-in, content-free aggregate diagnostics. Compare physical typing on Fold8 cover and inner screens before tuning raw hit targets.

## Capabilities

### New Capabilities

- `tap-decoding` covers evidence from committed taps, bounded decoding of the active word and its preceding tapped boundary, and choosing a range-aware repair from the strip.

### Modified Capabilities

## Impact

The affected paths are the letters page in `PopKeys`, touch forwarding in `DockView`, the tap trail and lexical scorer, and strip decisions and editor transactions in `VoicebarService`. The design builds on the current implementations of `fast-reliable-autocorrect` and `space-slips`. There are no published capabilities in the current OpenSpec inventory.

Out of scope are key-popup rendering, dictation, swipe recognition changes, new cloud calls, persistent touch profiles, and changes to the phrase or sentence cleanup policy. Existing field restrictions, explicit spelling choices, and undo remain in force.
