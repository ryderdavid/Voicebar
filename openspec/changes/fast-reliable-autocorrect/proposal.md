# Proposal: Fast Autocorrect and Settled Gboard Return

## Why

Ordinary typing can leave an obvious adjacent-key typo unchanged, while correction feedback feels late. Source inspection found candidate exclusion based on touch position, a 120 ms delay before contextual checking, repeated foreground work, and automatic learning that can protect an unnoticed typo; the exact path behind Ryder's reported `thr` miss was not captured.

The Gboard return overlay also freezes its coordinates during the keyboard's slide-in animation, leaving it pinned near the screen bottom. Its initial anchor must be measured after Gboard settles, followed by a deliberate entrance animation.

## What Changes

- Make ordinary spelling correction an immediate, bounded local operation. The highlighted replacement and Space acceptance use the same decision, without waiting for a neural model or timer.
- Generate plausible neighboring-key and single-edit candidates before ranking them. A touch position may influence ranking but cannot by itself exclude an adjacent-key spelling correction.
- Separate spelling validity from the existing frequency corpus. Corpus entries and passive repetition do not establish that a token is an intended word.
- Keep contextual inference optional and asynchronous, with at most one running request and one replaceable pending request. It must not delay typing, Space, or the initial correction preview.
- Reuse an editor snapshot and indexed lexical data instead of repeating broad dictionary scans and editor queries for the same text state.
- Preserve explicit personal words, correction undo, field privacy, autocorrect-off, and displayed next-word acceptance on subsequent spaces.
- Remove the rejected `thr` replacement workaround from any delivered build. `thr` is an acceptance example for the general algorithm, not a special-case rule.

- Keep the Gboard mic overlay hidden for at least 500 ms after appearance and capture its anchor only after valid keyboard/key geometry is stable. Preserve that anchor through toolbar and suggestion changes.
- When Gboard's native mic is present, use it as the visual starting point: pulse Voicebar's color outward from the same center and transition to Voicebar's mic with a small spring overshoot. Keep the overlay window fixed; use the simpler centered fill/fade when no native mic is available. Respect disabled animations and cancel pending appearance work on hide or rotation.

## Capabilities

### New Capabilities

- `typing-correction`: Local candidate generation, lexical validity, visible correction decisions, Space acceptance, and intentional learning.
- `typing-responsiveness`: Bounded foreground typing work, editor-state reuse, and background contextual scheduling.
- `gboard-return-placement`: Settled initial anchoring, fixed placement during an appearance, and an expressive accessible entrance.

### Modified Capabilities

None. The project currently has no canonical specs under `openspec/specs`.

## Impact

The Gboard addition affects `GboardButtonService` appearance scheduling and mic-overlay drawing. The explicitly selected standalone bubble and return-bar styles retain their behavior.

Primary typing areas are `WordSuggester`, `TapCorrector`, `VoicebarService`, `TypingPolicy`, `SemanticEdit`, the suggestion-strip contract, and bundled lexical assets. The existing neural models remain available; no new runtime service or network dependency is proposed. A redistributable spelling lexicon needs selection, license review, and attribution during implementation; frequency data remains a ranking input.

`voicebar-0ib` is the authoritative implementation issue. Implementation work is tracked in Beads, not Markdown checklists.

## Out of Scope

Changing keyboard geometry or the separate return-bar/standalone-bubble styles; replacing or retraining the neural models; adding typo-specific pairs; changing dictation behavior; weakening literal/password/search-field safeguards; changing the meaning of autocorrect-off.

Ryder authorized implementation, a signed APK build, delivery and installation on 2026-11-15. The instruction to stop testing remains in force: no tests, benchmarks or phone UI checks. Build/static checks and installation metadata form the release evidence; latency targets remain unmeasured.
