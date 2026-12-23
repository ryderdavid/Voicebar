## Why

On a gradient Gboard theme the way-back button shows a flat square behind it, and it takes about 0.9 s to finish appearing. Separately, "Round colors to pleasant ones" turns Solarized apps terracotta or green, though their own palette is well known. Beads: voicebar-j2hi, voicebar-s0tx.

## What Changes

- The way-back button on Gboard's voice key is a circle with nothing drawn around it.
- It starts appearing after about 250 ms instead of 600 ms, with a shorter entrance, and checks its position once more after Gboard has settled.
- Rounding recognises Solarized Light and Dark backgrounds and uses those palettes.

## Capabilities

### New Capabilities
- `gboard-return-placement`: how the way-back button is drawn and when it appears. Replaces the 500 ms minimum wait and matched backing planned in `fast-reliable-autocorrect`.
- `app-color-matching`: the palettes a matched app color rounds to.

### Modified Capabilities
<!-- none in the main specs yet -->

## Impact

`GboardButtonService`, `GboardGeometry`, `Palette`, one settings string, and tests. No new preference.
