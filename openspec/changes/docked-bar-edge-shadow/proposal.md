# Proposal

## Why

The docked VoiceBar meets the app above it with a hard color step and nothing else. Gboard's suggestion row shows that an almost invisible soft edge is enough to say "the keyboard starts here" without competing with the app's own composer, which already carries the more obvious shadow. Ryder asked for "the ever-so-tiniest shadow" in that spirit.

## What Changes

- The docked bar in voice mode (the bar with its pull handle, idle or dictating) draws a hairline-soft fade along its top edge only: darkest at the surface's top pixel row and gone within 1.5 dp, drawn just inside the surface so it never needs pixels above the window.
- The fade starts at the surface's real top edge wherever that is: above the pull handle, and below any see-through room held for a first-run tip or the floating hint.
- It stays faint in the light theme, the dark theme, and when the bar matches the app's color.
- Follow-up (voicebar-rha): Ryder asked for the same boundary on the open ABC (tap) keyboard. The keyboard is the same edge-to-edge docked surface, so it gets the same fade at that surface's top edge (the app/keyboard boundary, not the top of the voice controls under the keys), including when opened from the floating pill and below a menu's see-through room.
- Out of scope: the floating pill and the collapsed record pill (they keep their existing Material shadow), the open cursor pad (unchanged), any transparency change, insets or measured height, touch areas and gestures, settings, and the Gboard suggestion-strip integration.

## Capabilities

### New Capabilities
- `docked-bar-surface`: how the docked bar's surface meets the app above it, starting with the soft top-edge fade and the modes it does and doesn't apply to.

### Modified Capabilities
<!-- none: the project has no main specs yet -->

## Impact

- `DockView.onDraw` (the docked surface branch) and one cached paint/shader for the fade.
- `DockViewTest`: Robolectric native-graphics pixel checks for the fade (light, dark, app-matched, with a tip's room) and for the open tap keyboard (docked, from floating, under its menu's room), the unchanged cursor pad and floating/collapsed modes, plus layout invariance.
- No change to `VoicebarService` insets, `PopKeys`, `Palette`, settings or the Gboard bridge.
