# Design

## Context

See proposal.md for motivation. The current path calls `updateKeys()` after typing and again from editor-selection callbacks. That path can query the editor repeatedly, scan dictionary buckets, recompute completion/letter statistics, and update composing spans. `previewCorrection()` offers a synchronous statistical result but delays contextual work by 120 ms. Contextual correction, predictions, and swipes share a serial executor. Space accepts only a cached visible preview and cancels pending correction work.

`words_en.txt` is a 60,000-entry frequency corpus containing `thr`; membership currently makes a token “real.” `WordSuggester.slips()` can exclude a substitution before context scoring based on the actual tap position. Passive counts become personal-word protection after two occurrences. These are established source behaviors, not a reconstruction of Ryder's specific keystroke or a measurement of device latency.

The rejected special-case pair has been removed from the checkout. Installed 1.10.5 still contains it. Other work has used this checkout concurrently, so any eventual build should use a stable snapshot and a separate output directory.

## Goals / Non-Goals

**Goals:** make local spelling decisions cheap, complete, and visible before Space; keep the same decision from preview through acceptance; preserve intent and field restrictions; reduce unnecessary foreground and background work.

**Non-Goals:** force every unknown token to become a dictionary word, use neural inference as a prerequisite for ordinary spelling correction, add a new model instance, tune the existing model weights, or execute tests/profiling under the current stop-testing instruction.

## Decisions

### 1. Separate validity, frequency, and explicit intent

Introduce an immutable bundled spelling lexicon with documented redistribution rights, provenance, and word-form rules. Use the existing corpus for ranking, not lexical validity. Personal dictionary entries, persisted explicit undo/keep choices, and existing intentional correction preferences remain authoritative. Capitalized names, acronyms, mixed identifiers, and restricted fields retain conservative handling.

Passive counts influence ranking only for eligible words. A token that repeatedly survived an automatic decision is not thereby explicitly accepted. Historical counts retain their data but lose their ability to establish protection. Preserve explicitly kept words and dictionary entries during migration; do not erase the user's dictionary or silently infer that rare words are typos.

Rejected alternatives: deleting `thr` alone leaves the same defect for other corpus artifacts; using a frequency threshold as a spelling dictionary falsely rejects valid rare words; trusting two passive occurrences continues to reinforce misses.

### 2. Generate candidates independently of touch certainty

Use a compact lexical index for bounded edit lookup: one neighboring-key substitution, transposition, insertion, or deletion. Key adjacency comes from the keyboard layout, not proximity of the recorded finger position to the intended key. Retain supported broader edit candidates only when they fit the same bounded budget. Normalized tokens longer than 48 characters bypass automatic correction.

For ordinary misspellings, rank valid candidates by edit shape, lexical frequency, available tap likelihood, and explicit preferences. Tap likelihood is a bounded ranking contribution, never a veto for a direct neighboring key. Keep legitimate original words and ambiguous candidates unchanged. The `thr` example must resolve through these general rules; no new literal typo-to-word mapping is introduced. Preserve unrelated existing capitalization/contraction rules.

Include indexed top completions and aggregate next-letter weights for each prefix, so refreshing the strip does not walk the frequency corpus or resort passive history on every key. Refresh learned-word overlays only when learning changes. Build the index off the typing thread and reuse it; avoid scanning every same-length and next-length corpus entry on each key. Cap ranked results at 64 candidates with deterministic ordering so bounded lookup does not depend on corpus iteration order. Candidate truncation must preserve the strongest local single-edit candidates and expose a diagnostic category when the search budget is exhausted.

Rejected alternatives: simply loosening every confidence threshold risks changing valid words; retaining the current hard touch cutoff prevents later language evidence from rescuing the intended word.

### 3. Make one local decision per input revision

Maintain an editor snapshot keyed by input session, text revision, cursor/selection, field policy, lexical revision, and explicit preference revision. Apply known keyboard edits to the local snapshot. Reconcile editor notifications; identical echoes do not redo the work. On an external edit or uncertain connection, obtain a fresh bounded snapshot before accepting anything.

Cache model availability and lexical readiness outside key handling; a keystroke must not stat model files or reparse dictionary storage. Use an indexed local engine to produce a decision containing the original token/range, replacement or abstention, and reason. No debounce, model future, disk read, or model initialization is allowed in this path. Space, Backspace, and suggestion taps consume that decision rather than independently recomputing a replacement.

Capture the visible decision on Space press after committing any preceding rolled-over letter. Hold it through release; model results arriving during the press wait until the next input revision. Preserve existing long-press/drag-on-space cursor behavior: a gesture does not commit a captured word. If the decision is absent or stale, preserve the typed text and insert normal spacing rather than blocking or silently accepting an unseen candidate.

Update highlight spans only when their range or state changes. Complete a composing decoration before surrounding-text edits, preserve original text on span failure, and retain the existing correction undo transaction. Editors without span support use the strip indication. Do not replace user text merely to refresh an unchanged decoration.

Rejected alternatives: waiting for the model on Space restores latency; accepting whatever result arrives later can change a word the user already committed; always trusting a local buffer misses app-driven edits.

### 4. Keep contextual refinement opportunistic

The existing model can refine a current visible candidate set and produce next-word predictions. Remove the mandatory 120 ms delay from the local decision path; any scheduling/coalescing of contextual work must not defer local feedback. Submit contextual refinement only for a changed eligible context/candidate set at a word boundary or after a 150 ms typing pause, never on every key or on an identical editor callback. That pause applies only to optional refinement; the local correction is already visible and acceptable. Next-word prediction requests at a completed boundary do not inherit the pause. Each unchanged revision receives at most one refinement request; there is no recurring idle inference.

Use a latest-request scheduler around the existing serial model owner, with at most one running request and one replaceable pending contextual request. Drop obsolete pending requests before native inference. Do not try to interrupt native inference unsafely; let an already-running call finish and discard its result when stale. Prioritize a visible next-word request over obsolete refinement at the next scheduling boundary. Keep model instances serialized and avoid creating a second model just to reduce queue time.

Results must match session, revision, selection, policy, and visible decision state before publication. No background result from this preview pipeline edits a previously committed word. Existing sentence-level rechecking remains separate and retains its existing policy and undo guarantees. Closing the keyboard cancels pending work and prevents new submissions for that session.

### 5. Make latency targets explicit without claiming measurement

Proposed warmed Fold8 budget: keyboard-owned work p95 <= 8 ms, p99 <= 16 ms per letter/Space. Exclude editor-process waits and presentation from this budget but report them separately if measurement is later authorized. Cold lexicon initialization is also separate; input must continue while it loads. These targets are unmeasured and not claimed as achieved.

Optional diagnostics contain only monotonic durations, queue depth, revision identifiers, and reason categories. No raw words, context, candidates, or touch coordinates are logged. Keep diagnostics opt-in and bounded; there is no background monitoring task.

### 6. Anchor only after Gboard has settled

Use an appearance-scoped state machine in `GboardButtonService`: hidden, waiting, measuring, and anchored. Start the monotonic appearance clock when a usable Gboard IME window first appears. Keep the mic overlay and any fallback hidden for the first 500 ms; do not reuse or display an early measured rectangle. Content events do not restart this minimum-delay timer.

After the minimum delay, read fresh IME bounds and a fresh candidate key rectangle. Require two consistent observations at least 100 ms apart, allowing at most 1 dp rounding variation. The keyboard must be visible and within the current display; the candidate must lie inside its settled bounds. If either rectangle changes, restart the stability observation, not the whole appearance clock. In the usual case the button appears at about 600 ms; a longer animation waits longer rather than freezing an in-flight frame.

Use a dedicated settling callback instead of the existing shared refresh runnable, whose schedule is replaced by content and surface-sampling events. Each callback checks an appearance generation and re-reads current window state. Poll only during the initial settling attempt, at 100 ms intervals after the 500 ms hold; after 1.5 seconds without valid stable geometry, stop periodic polling and await relevant Gboard geometry/content events before another bounded observation. Never force-capture unstable coordinates at a deadline.

Once stable, save the final rectangle and attach the button there. Suggestions, toolbar contents, and color samples cannot move it or replay its entrance. If key metadata remains unavailable but IME bounds are stable, the existing fallback bubble can appear at a position derived from those stable bounds; it must not be placed from the opening animation. The explicitly selected standalone bubble and return-bar styles are outside this change.

Hide, IME switch, return-style change, service destruction, or a rotation/display-size change cancels settling and entrance work and invalidates the generation. Reopening starts a fresh settling cycle. Theme-only changes refresh colors without treating the keyboard as a new appearance or discarding a valid anchor.

Rejected alternatives: delaying only the drawing while caching the first rectangle preserves the bug; a single fixed timeout can still capture a longer animation; resetting a debounce on every content event can postpone the button indefinitely while the user types.

### 7. Pulse out of Gboard's own mic

Ryder's supplied screenshot shows the native white Gboard mic at the right end of its top toolbar and the misplaced blue Voicebar overlay near the bottom. The native top-right mic is the intended visual origin. The blue button must not travel upward from its erroneous old position.

Preserve placement provenance along with the settled rectangle: a positively identified native mic versus an inferred vacant toolbar slot or fallback bubble. When the native mic is present, leave that live button visible during the settling wait and at the start of the transition. Do not blank it with an opaque rectangular backing before the animation begins, copy the screenshot into the product, or require new screenshots/OCR for the effect.

Attach a transparent overlay at the native mic's settled position and final size. Reveal Voicebar's accent fill radially from the shared center over the existing button, so the color appears to bloom out of it. A restrained single halo/overshoot can accompany the fill, clipped within the allocated slot. As the opaque accent fill covers Gboard's glyph, fade/scale in Voicebar's mic with matched alignment; do not leave two superimposed mic glyphs visible. Complete the matched-surface backing only as the takeover covers the old control, leaving no residual old icon, white edge, or rectangular flash. Finish in the normal Voicebar return-button appearance.

Target roughly 300 ms overall: a short outward color reveal followed by a restrained spring settle near 1.04 to 1.0 scale, with the icon transition overlapping the latter part. These are proposed motion values, not a claimed official Material preset or measured device result. This is one entrance pulse, never a repeating attention animation.

Use the existing custom drawing/spring approach; no new animation library is required. Keep the visual origin at the detected native mic's center, drawing within the allocated key, and never animate `WindowManager` position or size. The native button remains available during settling; Voicebar takes over input and accessibility labeling when its visible entrance begins, without an invisible overlay blocking the waiting period or forwarding a tap to both controls. Cancel entrance work on detach and never let it recreate a hidden overlay.

When Gboard's native mic is disabled or cannot be positively identified, use the already specified centered expansion/fade at the stable inferred slot or fallback location. Do not pulse from a guessed or unrelated Gboard button. An existing anchored button does not chase a native mic that moves or disappears later.

Respect Android's animation enablement/duration settings. With animations disabled, show the final Voicebar appearance directly after the geometry-settling gate, with no pulse or intermediate blank frame. A background color refresh or repeated accessibility event does not restart the entrance.

## Risks / Trade-offs

- Broader candidate generation can overcorrect names → separate valid-word and explicit-intent protection, preserve casing/literal-field gates, and abstain on ambiguity.
- A clean lexicon can omit specialist vocabulary → retain personal terms and explicit undo, allow unchanged input, and document lexicon provenance.
- Historical passive counts lack provenance → retain counts for ranking but do not grant protection from them; preserve separately stored explicit keeps.
- Editor buffering can desynchronize → invalidate on selection/external edits and recheck session/range before committing.
- Background native calls cannot safely be interrupted → coalesce pending work and discard stale results; never make typing await completion.
- Numeric budgets cannot be guaranteed from source review → label them targets until authorized measurements exist; no synthetic numbers or silent testing.

- Accessibility bounds can lag behind visible animation → delay first measurement, require stable window and key bounds inside the display, and avoid forced capture on timeout.
- A native-origin transition can show doubled glyphs or a blanking flash → keep the native button visible initially, mask its glyph with the expanding fill before revealing the replacement glyph, and complete the backing as part of that takeover inside fixed bounds.

## Migration Plan

Implement behind an internal rollout switch that falls back to the previous general correction path, not to the rejected hardcoded pair. Keep persisted counts readable, preserve explicit keeps and personal dictionary entries, and introduce lexical provenance/version metadata without destructive resets.

The Gboard placement addition requires no preference migration. Preserve the selected return style and keep appearance state ephemeral.

The authorized 1.10.6 release replaces installed 1.10.5 and contains no `thr` special case. Source review must establish preservation of field-policy, undo, and migration contracts. The behavioral scenarios in the specs define future regression coverage; they do not authorize test execution. Honor Ryder's stop-testing instruction unless explicitly changed, and report any remaining empirical verification as unperformed.

## Open Questions

Implementation uses the official SCOWL 2020.12.07 published release, English/US/UK word and contraction lists through size 60: 104,279 expanded lowercase ASCII forms. THIRD_PARTY.md records the source and generated SHA-256 hashes, selection rules, reproducible generator, and bundled license. In-memory hash membership and immutable range indices separate validity from frequency ranking. No runtime download is needed.
