## Why

Ryder wants Gboard and Voicebar's voice bar to be the two main ways to write, with Voicebar's own keyboard still close by. Today a tap on ABC opens Voicebar's keyboard and a hold opens Gboard. Bead: voicebar-z6j3 (follows voicebar-1163).

## What Changes

- By default, a tap on ABC opens Gboard and a hold opens Voicebar's keyboard.
- The existing setting "Tapping ABC opens" stays, for anyone who wants it the other way. A choice already made there is kept.
- Welcome text, the ABC tip, Help, the README and the product page describe the new way round.

Out of scope: the other ways to reach either keyboard (flicking up on the bar's handle, holding ⋮ on Voicebar's keyboard, the way-back button), and the remembered mode.

## Capabilities

### New Capabilities
- `abc-key`: what a tap and a hold on ABC open.

### Modified Capabilities
<!-- none -->

## Impact

`Prefs.DEFAULT_ABC_TAP`, strings, README, docs/index.html, and tests that tapped ABC to reach Voicebar's keyboard. No new code path.
