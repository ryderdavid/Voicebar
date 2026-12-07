# Spec Delta

## Purpose

Use the evidence from fast taps to offer plausible spelling and word-boundary repairs while preserving deliberate key presses, explicit spellings, and editor state.

## ADDED Requirements

### Requirement: Faithful tap evidence

The keyboard SHALL preserve the current protected centers for letters and Space and emit each committed tap once in press order during two-thumb rollover. Decoding SHALL distinguish measured contact, rollover and missing evidence, and SHALL use the geometry in effect for that contact. A canceled, swiped, held-alternate, or cursor-drag gesture SHALL NOT contribute a fictitious ordinary tap to a word repair.

#### Scenario: Overlapping thumbs at the letter boundary

- **WHEN** a second letter goes down before the first lifts, followed by releases in either order
- **THEN** each intended center press appears exactly once in press order, with its own evidence

#### Scenario: Layout changes during entry

- **WHEN** keyboard width, height or handedness changes during a word
- **THEN** an earlier touch cannot be scored at the wrong layout position, and typing continues using valid evidence

### Requirement: Reachable and relevant repairs

For eligible prose, the keyboard SHALL compare literal input with repairs involving up to two neighboring-letter substitutions or one tapped boundary plus one letter edit. Bounded ranking SHALL use evidence across the tap span, lexical evidence and available preceding context. Plausible manual repairs SHALL appear ahead of unrelated prefix completions.

#### Scenario: Uncertain first letter

- **WHEN** the taps for “ine” begin near the I/O boundary after “The” and “one” is a plausible one-edit repair
- **THEN** “one” is selectable among the three displayed options without requiring a phrase or sentence check, and ambiguous evidence can leave the original unchanged on Space

#### Scenario: Two neighboring substitutions compete with a common word

- **WHEN** taps spelling “roght” lie near R/T and O/I after “was too,” and the calibrated tap evidence and current language context together favor “tight” over “right”
- **THEN** “tight” ranks ahead of “right”
- **AND** weaker or conflicting evidence may offer alternatives without authorizing an automatic replacement

#### Scenario: Two slips with no competing repair

- **WHEN** an unknown word such as “kigratr” is two slips from one clear repair (“migrate”), the bounded local search offers no other repair, and the taps sit on the keys' centers or lean toward the keys meant
- **THEN** the wider indexed search runs off the input thread during the typing pause, and its repair becomes the visible automatic correction that Space accepts
- **AND** where another repair competes (“right” against “tight”), the two-slip repair is offered without authorizing an automatic replacement
- **AND** in a word under six letters, where two slips usually reach several words, the two-slip repair is only offered

#### Scenario: Accidental boundary and extra key

- **WHEN** a tapped “ma kde” has evidence of a stray boundary and an extra letter and “made” is a plausible repair
- **THEN** the strip can present “made” for the whole span even when “ma” is a listed word
- **AND** intentionally separated known words such as “a part” stay separate

#### Scenario: Model unavailable or lookup budget reached

- **WHEN** contextual scoring is unavailable or a candidate search reaches its limit
- **THEN** the next key commits immediately, current bounded alternatives may be offered, and an incomplete search alone cannot authorize a new automatic repair

### Requirement: Exact visible choice and reversible replacement

Each repair choice SHALL apply to its displayed source span in the same editor state. A strip tap or a plain Space accepting a **visible automatic correction** SHALL replace the full span once with the displayed text and normal trailing spacing. Immediate Backspace SHALL restore the exact prior typed span, including stray keys, spaces, and case. Rejection SHALL continue to protect the restored input from an immediate repeat.

#### Scenario: Manual choice covers both pieces

- **WHEN** the user chooses the displayed “made” repair for “You ma kde”
- **THEN** the field reads “You made ” and immediate Backspace restores “You ma kde”

#### Scenario: Ambiguous repair at Space

- **WHEN** a plausible repair is visible solely for manual selection and the user presses Space
- **THEN** the literal text and its ordinary trailing space remain in the editor

#### Scenario: Choice becomes obsolete

- **WHEN** a strip slot or Space is pressed, and before completion the field, selection, text, or applicable policy changes
- **THEN** releasing it cannot apply a stale repair in the new state
- **AND** a newer asynchronous result cannot change the choice already under the finger

### Requirement: Policy and timing bounds

The new decoder SHALL act only on eligible tapped prose in full-correction mode. It SHALL honor literal and private fields and spans, explicit words and spelling choices, the autocorrect switch, learning restrictions, and the application's suggestion-strip policy. Its word/strip behavior SHALL work with sentence and phrase services disabled. Optional background work SHALL be bounded and discarded on a stale revision.

#### Scenario: Protected or literal input

- **WHEN** the input is a password, URI, identifier, quoted search, or a field with suggestions suppressed, or the user switches off autocorrect
- **THEN** no new automatic tap repair edits that input, and a suppressed strip stays hidden
- **AND** the new path does not expand the existing narrow prose-search exception or persist evidence from private input

#### Scenario: Later keys arrive before a wider result

- **WHEN** typing advances the revision while word expansion, a finished-word recheck or contextual refinement is pending
- **THEN** that stale word result cannot edit newly entered text or its strip, and no pending job delays the next tap

### Requirement: Content-free attribution

Diagnostics SHALL be opt-in, bounded and local. Live measurements SHALL separate raw classification, candidate availability and rank, strip presentation, acceptance, asynchronous expiry and delayed cleanup outcomes. They SHALL exclude text, key identities, coordinates, candidate strings and reconstructible per-touch sequences. Sensitive input SHALL produce no tap diagnostics.

#### Scenario: Investigating a miss

- **WHEN** a tester runs the same public fixture through the tap surface, strip and editor with diagnostics enabled
- **THEN** fixture assertions can identify the first diverging stage, and live diagnostics expose only aggregate categories and timing buckets
