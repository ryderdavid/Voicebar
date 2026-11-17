# Spec Delta

## Purpose

Place Voicebar's return button over a settled Gboard keyboard and introduce it with expressive motion while keeping its position predictable and stable.

## ADDED Requirements

### Requirement: Initial placement waits for settled geometry
In voice-key return mode, the overlay SHALL stay hidden for at least 500 ms after Gboard appears. It SHALL capture its initial position only from fresh, valid keyboard and key bounds observed stable at least 100 ms apart. A longer animation SHALL extend the wait rather than cause an unstable frame to be pinned.

#### Scenario: Keyboard slides up from the screen bottom
- **WHEN** Gboard's initial key coordinates are near the screen bottom during slide-in
- **THEN** no return overlay is displayed or anchored to those opening coordinates
- **AND** after the minimum delay and stable observations, the return button appears at the settled key position

#### Scenario: Animation takes longer than the minimum delay
- **WHEN** Gboard is still moving after 500 ms
- **THEN** the button remains hidden until its placement geometry stabilizes
- **AND** no timeout forces capture of the moving position

#### Scenario: Content changes while geometry settles
- **WHEN** toolbar or suggestion content generates events during the initial wait
- **THEN** those events do not repeatedly restart the minimum appearance delay
- **AND** genuinely changed placement geometry still restarts the stability observation

### Requirement: Settled anchor persists through content changes
Once displayed, the return button SHALL retain its settled screen rectangle throughout that keyboard appearance. Suggestion, toolbar-content, and color changes SHALL NOT relocate the button or replay its entrance. Rotation or a display-size change SHALL start a fresh settling cycle.

#### Scenario: Toolbar switches to suggestions
- **WHEN** an anchored Gboard changes its toolbar into a suggestion row
- **THEN** the return button retains its exact screen position and size

#### Scenario: Display rotates
- **WHEN** the screen rotates while the return button is visible
- **THEN** the old overlay disappears and a new anchor is measured only after Gboard settles in the new orientation

#### Scenario: Theme color changes
- **WHEN** a theme or sampled surface color changes without invalidating the display geometry
- **THEN** the button's colors update without moving its anchor or restarting the entrance

### Requirement: Entrance pulses from the native mic when available
When Gboard's native mic is positively identified, the settled return button SHALL appear to emerge from that control: Voicebar's color expands from its center and the glyph transitions into Voicebar's mic. The native button SHALL remain visible until the takeover starts, without an initial opaque blanking flash. Entrance SHALL play once, with fixed overlay geometry and drawing confined to its allocated slot.

#### Scenario: Native mic supplies the visual origin
- **WHEN** the visible native Gboard mic has a settled location and animations are enabled
- **THEN** Voicebar's accent color pulses outward from that same mic center, softly overshoots, and settles into the return button
- **AND** the mic glyph transitions without a persistent doubled icon or leftover native-button edge
- **AND** the button never travels from the screen bottom or changes its anchored window position or size

#### Scenario: No native mic is available
- **WHEN** Gboard's native mic is disabled or cannot be positively identified but a stable fallback location exists
- **THEN** the return button uses a centered expansion and fade at that stable location
- **AND** no unrelated Gboard control is used as a fabricated animation origin

#### Scenario: Repeated accessibility events arrive
- **WHEN** further content or color events arrive during or after entrance
- **THEN** the entrance continues or stays completed rather than restarting or pulsing repeatedly

### Requirement: Motion and lifecycle respect accessibility and visibility
The entrance SHALL honor Android animation enablement and duration settings. Hide, keyboard switch, return-style change, service destruction, or geometry-invalidating rotation SHALL cancel obsolete appearance work. A hidden or waiting overlay SHALL NOT intercept touches, and an obsolete callback SHALL NOT show it later.

#### Scenario: Animations are disabled
- **WHEN** Gboard has settled while Android animations are disabled
- **THEN** the return button appears in its final state without entrance motion

#### Scenario: Keyboard closes before placement
- **WHEN** Gboard closes during the settling delay or stability observation
- **THEN** no button appears from that abandoned appearance
- **AND** reopening Gboard starts a new settling cycle

#### Scenario: Keyboard closes during entrance
- **WHEN** Gboard closes while the foreground is animating
- **THEN** the overlay and its animation are removed without a later callback restoring them

### Requirement: Unavailable geometry does not restore early-frame placement
If key metadata is unavailable, the voice-key mode's fallback SHALL wait for stable, valid IME bounds before appearing. Invalid geometry SHALL leave the return overlay hidden without continuous unbounded polling. This change SHALL preserve the explicitly selected standalone-bubble and return-bar modes.

#### Scenario: Key layout cannot be read
- **WHEN** Gboard has stable window bounds but its key metadata remains unavailable
- **THEN** the fallback bubble can appear using those settled bounds rather than the keyboard's opening frame

#### Scenario: Window bounds remain invalid
- **WHEN** Gboard does not yield valid stable bounds within the bounded initial observation period
- **THEN** the overlay remains hidden and waits for relevant geometry events rather than continuously polling or pinning a guessed position
