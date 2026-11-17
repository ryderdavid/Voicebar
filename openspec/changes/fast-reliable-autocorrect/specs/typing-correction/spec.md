# Spec Delta

## Purpose

Provide reliable, visible spelling correction while preserving deliberate wording, literal fields, and the user's ability to undo a replacement.

## ADDED Requirements

### Requirement: General local typo correction
The keyboard SHALL recognize ordinary adjacent-key, transposition, missing-letter, and extra-letter errors through general lexical rules. Touch position SHALL influence candidate ranking without alone excluding an adjacent-key correction. A corpus entry SHALL NOT by itself establish spelling validity. Ambiguous input SHALL remain unchanged.

#### Scenario: Adjacent-key mistake without contextual inference
- **WHEN** an unprotected lowercase `thr` is typed in an ordinary correction-enabled field and no contextual model result is available
- **THEN** `the` is offered as the center correction using the general algorithm, including when the R tap is toward its side away from E
- **AND** no `thr`-specific replacement pair is used

#### Scenario: Other edit shapes use the same engine
- **WHEN** `teh`, `becuase`, or `wouldd` is typed under the same conditions
- **THEN** the keyboard offers `the`, `because`, or `would` respectively through general candidate generation

#### Scenario: Uncertain original remains the user's choice
- **WHEN** a token has multiple plausible replacements without a clear lexical preference, or no suitable replacement
- **THEN** Space preserves the token rather than choosing arbitrarily

### Requirement: Visible correction and Space agree
The keyboard SHALL show the pending replacement in the center and mark the current word in editors supporting composing decoration. Space SHALL accept the decision visibly presented when the press begins and append one space. Background results SHALL NOT substitute a different word during that press or retrospectively change the accepted word through this mechanism.

#### Scenario: Space follows the final letter immediately
- **WHEN** a local typo decision exists and Space is pressed before a contextual result arrives
- **THEN** the visible local correction is accepted immediately, without a timer or model wait

#### Scenario: Result arrives during the press
- **WHEN** the center shows one replacement as Space is pressed and a contextual result arrives before release
- **THEN** the keyboard commits the replacement shown at press start

#### Scenario: Editor cannot display spans
- **WHEN** the editor does not support composing decoration
- **THEN** the correction remains identifiable in the center suggestion and has the same Space behavior without modifying editor text to simulate a highlight

### Requirement: Learning reflects intent
Passive token repetition SHALL NOT grant immunity from correction. Explicit dictionary entries and explicit rejection through correction undo SHALL remain protected. Existing passive usage counts SHALL remain ranking data, not proof of intentional spelling.

#### Scenario: Repeated missed typo
- **WHEN** an unnoticed typo has previously been committed unchanged twice, including by an older release
- **THEN** those counts do not prevent the general engine from offering a correction now

#### Scenario: User deliberately keeps a word
- **WHEN** the user adds a term to the personal dictionary or undoes its correction with Backspace
- **THEN** that explicit choice is preserved across editor sessions and migration

### Requirement: Field policies and undo are preserved
The keyboard SHALL honor existing autocorrect-off, sensitive-field, literal-input, and NO_SUGGESTIONS policies. Existing conservative prose-search correction SHALL retain its narrower policy. Immediate Backspace after a replacement SHALL restore the original spelling and remove the correction's trailing space.

#### Scenario: Restricted or literal input
- **WHEN** a password, URI field, literal search, or disabled-autocorrect field is edited
- **THEN** the new local correction path does not override the existing prohibition on replacement
- **AND** NO_SUGGESTIONS fields do not acquire a correction strip or highlight

#### Scenario: Undo after a local correction
- **WHEN** Space changes `thr` to `the ` and Backspace is pressed immediately
- **THEN** the field returns to `thr` and the explicit rejection is retained

#### Scenario: Cursor or field changes while context is pending
- **WHEN** the cursor, selection, text, or input session changes before a contextual result returns
- **THEN** that obsolete result cannot alter the current editor or suggestion decision

### Requirement: Successive spaces accept displayed predictions
After a word boundary, Space SHALL accept the displayed center next-word prediction when allowed by the current field policy. Without a current displayed prediction, Space SHALL insert an ordinary space without waiting, substituting a stale prediction, or creating a period.

#### Scenario: Continue from the suggestion strip
- **WHEN** a current next-word prediction is visible after a correction and Space is pressed again
- **THEN** that prediction is inserted with a trailing space
- **AND** another Space can accept the next prediction once it is displayed

#### Scenario: Prediction is still computing
- **WHEN** Space is pressed before a prediction is displayed
- **THEN** an ordinary space is inserted immediately
