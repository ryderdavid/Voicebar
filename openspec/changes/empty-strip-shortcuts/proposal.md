# Empty-field strip shows the shortcut row keys

## Why

Ryder wants the tap keyboard's suggestion strip, when nothing is typed, to offer the same shortcuts as the voice bar's shortcut row (select all, cut, copy, paste, undo, voice filter, or whatever he picked), instead of the recent clip, last dictation and emoji cell. Bead: voicebar-vnp1.

## What Changes

- An empty field's strip shows the shortcut row's keys as glyphs, one equal cell each, in the bar's order (edit keys, then the voice filter).
- The keys are the ones chosen in Settings, shown even when the row itself is hidden from the bar.
- A tap does exactly what the bar's key does; a key that can't act (Cut or Copy without a selection, Paste with an empty clipboard) is dimmed and does nothing.
- Space and its flick never trigger a key. An extension's suggestion still comes first.
- The old clip, last-dictation and emoji cells are removed (emoji stay one hold of the comma away).
