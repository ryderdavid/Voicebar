# Spec Delta

## Purpose

Keep typing, correction previews, and Space acceptance responsive while allowing optional contextual refinement without blocking user input.

## ADDED Requirements

### Requirement: Local decisions have no artificial wait
With lexical data ready, ordinary spelling correction and its initial preview SHALL have no intentional debounce. Letter entry and Space acceptance SHALL NOT wait for contextual inference, model loading, or a background queue. If lexical data is not ready, typing SHALL continue unchanged while initialization proceeds independently.

#### Scenario: Slow or disabled contextual model
- **WHEN** the contextual model is disabled, loading, unavailable, or occupied by another request
- **THEN** ready local spelling corrections and normal key entry remain available without waiting for it

#### Scenario: Cold keyboard start
- **WHEN** lexical data has not finished initializing
- **THEN** key input is preserved without waiting for initialization or attempting a late replacement of a committed word

### Requirement: Foreground latency budget
On a warmed Fold8, keyboard-owned foreground processing per ordinary letter or Space SHALL target p95 at or below 8 ms and p99 at or below 16 ms. Timing SHALL exclude editor-process waits and display presentation, which must be reported separately. These are acceptance targets; compliance SHALL NOT be claimed without measurements.

#### Scenario: Reporting performance evidence
- **WHEN** performance measurement is authorized and performed
- **THEN** results distinguish local processing, editor interaction, and visible presentation rather than presenting local processing as end-to-end latency
- **AND** cold initialization is reported separately from warmed typing

### Requirement: Stable state does not repeat expensive work
Multiple editor notifications for the same text, selection, field policy, and input session SHALL reuse the existing correction decision and suggestion state. A new user edit SHALL invalidate affected state before subsequent acceptance.

#### Scenario: Editor echoes a keyboard edit
- **WHEN** the editor reports the exact state already handled by a keystroke
- **THEN** the keyboard does not repeat lexical candidate generation, contextual submission, or identical composing-decoration writes

#### Scenario: External edit breaks the cached state
- **WHEN** the app changes text or selection independently
- **THEN** the keyboard refreshes the relevant state and does not reuse a stale correction

### Requirement: Contextual work stays bounded
Contextual refinement SHALL run only for an eligible current input state and SHALL coalesce obsolete requests. Repeated typing SHALL NOT accumulate an unbounded queue or start concurrent copies of a model. A late result SHALL be discarded if its input state is no longer current, and idle or hidden keyboards SHALL NOT trigger periodic inference.

#### Scenario: User types faster than inference completes
- **WHEN** several newer inputs arrive during one running contextual request
- **THEN** pending contextual work is reduced to the newest relevant request
- **AND** letter and Space handling proceeds independently

#### Scenario: Keyboard closes during inference
- **WHEN** the input view closes before a contextual result returns
- **THEN** pending work is discarded, the result cannot edit text, and no further inference is scheduled for that closed session

### Requirement: Diagnostics do not collect typed content
Any performance or decision diagnostics SHALL record bounded timings and categorical outcomes without raw input, surrounding text, candidate words, or touch coordinates. Diagnostic collection SHALL be disabled by default and SHALL NOT require a network service.

#### Scenario: A correction cannot be offered
- **WHEN** diagnostics are explicitly enabled and a correction is withheld
- **THEN** a category such as protected input, ambiguity, unavailable lexicon, or stale state can be recorded without logging the user's text
