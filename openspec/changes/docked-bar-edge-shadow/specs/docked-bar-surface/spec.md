# Spec Delta

## Purpose
How the docked VoiceBar's surface meets the app above it: a barely visible soft edge that marks where the keyboard starts without changing its size, color, or touch behavior.

## ADDED Requirements

### Requirement: Soft top edge on the docked voice bar
In the docked style, while the voice bar is showing (no cursor pad open above it), the bar's surface SHALL draw a soft fade along its top edge only. The fade MUST be darkest on the surface's top pixel row, MUST fade out completely within 1.5 dp, and MUST be drawn inside the surface so it is visible even when there are no pixels above the keyboard window. The surface's color below the fade, the pull handle, and the bar's controls MUST look as they did before.

#### Scenario: Idle docked bar
- **WHEN** the docked voice bar is idle with its pull handle above the controls
- **THEN** the surface's top pixel row is slightly darker than the surface color, and the surface is exactly its normal color from 1.5 dp below its top edge

#### Scenario: Dictating on the docked bar
- **WHEN** the user is dictating on the docked bar
- **THEN** the same soft edge stays at the surface's top edge

#### Scenario: Room held above the surface
- **WHEN** see-through room is held above the docked surface for a first-run tip
- **THEN** the fade starts at the surface's own top edge, below that room, and the room above the edge is not darkened by it

### Requirement: Soft top edge on the open tap keyboard
While the ABC (tap) keyboard is open on the docked surface, including when it was opened from the floating pill, the surface SHALL draw the same soft fade at its top edge, the boundary between the app and the keyboard, and not at the top of the voice controls under the keys. It MUST use the same strength, the same 1.5 dp extent, and the same placement below any see-through room.

#### Scenario: Opening the keyboard
- **WHEN** the user opens the ABC keyboard from the docked bar
- **THEN** the keyboard surface's top pixel row is slightly darker than the surface color, and the surface is exactly its normal color from 1.5 dp below that edge

#### Scenario: Keyboard opened from the floating pill
- **WHEN** the user opens the ABC keyboard from the floating pill
- **THEN** the keyboard's edge-to-edge surface draws the same soft top edge

#### Scenario: Menu room above the keyboard
- **WHEN** the keyboard's menu holds see-through room above the keyboard surface
- **THEN** the fade starts at the keyboard surface's own top edge and the room above it is not darkened

### Requirement: The edge stays barely visible
The fade SHALL stay subtle: on its darkest row it MUST darken the surface color by no more than 10% in the light theme and 20% in the dark theme, using the same rule when the bar matches the app's color (a light app color counts as light, a dark one as dark).

#### Scenario: Dark theme
- **WHEN** the docked bar is shown in the dark theme
- **THEN** the top row is darker than the surface color by at most 20%

#### Scenario: Matching the app's color
- **WHEN** the bar matches a light app color
- **THEN** the soft edge is drawn over the matched surface color with the light-theme strength

### Requirement: Other bar modes and layout are unchanged
The floating pill, the collapsed record pill and the open cursor pad MUST NOT draw this fade. Adding the fade MUST NOT change the bar's or the keyboard's measured height, the space reserved in the app, touch areas, or gestures.

#### Scenario: Opening the cursor pad
- **WHEN** the user opens the cursor pad from the docked bar
- **THEN** no fade is drawn

#### Scenario: Floating and collapsed
- **WHEN** the bar is floating or collapsed
- **THEN** it draws only its existing pill surface and shadow

#### Scenario: Height and gestures
- **WHEN** the docked voice bar shows its soft edge
- **THEN** its height is still the bar plus its pull handle and the handle's pull up and pull down gestures behave as before
