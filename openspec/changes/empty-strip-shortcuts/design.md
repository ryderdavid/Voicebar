# Design

- `StripChoice.Role.QUICK`: a strip choice whose `text` is the key's `QuickKey.pref`; it counts as a shortcut, so Space and flicks skip it.
- `VoicebarService.shortcuts()` returns `QuickKey.forStrip(prefs)` (parsed `quick_keys`, in `QuickKey.rowOrder`) for a field with nothing before or after the cursor and no selection; `stripChoices()` returns them alone when there are no repairs.
- `PopKeys` parts the strip into one cell per key when every choice is `QUICK` (`quickStrip`), draws each with `QuickKey.draw` (shared with the bar's row: the filter struck through when off, Select all's copy badge), dims keys the host says can't act, and maps touches by cell.
- `DockView`'s keyboard host sends a `QUICK` tap to its own `pressQuick`, so the strip and the row behave identically (Select all also copies with nothing selected, Fix last opens the bar's fix).
- Removed: `Role.CLIP`, `Role.DICTATION`, `Role.EMOJI`, the clipboard time tracking for them, and their drawing.
