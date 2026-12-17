## Why

With the number row on, Voicebar's keyboard is a band taller on every page so Space and ?123/ABC never move. The letters page fills that band with 1–0, but ?123 and =\< still have only three rows above the bottom one, so their keys stretch to fill it and come out about a quarter taller than the letters. Paging between letters and symbols makes every key jump in size. Ryder asked for the number row on the symbol pages too, so the keys are the same size everywhere. Bead: voicebar-vxu3 (follows voicebar-abm).

## What Changes

- With the number row on, ?123 and =\< show the same number row as the letters page: 1 to 0, the same height and place, with the same superscript and fraction holds.
- Below it each symbol page has three full rows the size of the letter rows, so every key on the symbol pages matches its letter-page neighbour in height.
- =\< keeps its three symbol rows under the number row.
- ?123's own digit row becomes the number row (no duplicate digits). In the row where q–p sit, ?123 gains a row of common marks: % ^ ~ | = [ ] { } \. Its @#$… row then lines up under a–l and its *"'… row under z–m, the same places those marks sit as holds on the letters.
- With the number row off, nothing changes: ?123 and =\< keep their four rows.
- The number pad, cursor pad and emoji panel are unchanged.

## Capabilities

### New Capabilities
- `number-row-symbol-pages`: the number row on ?123 and =\< when it is on, and the row sizes it gives those pages.

### Modified Capabilities
<!-- none archived yet; this supersedes number-row's "Number row only on the letters page" for ?123 and =\< (that change's spec is updated to match) -->

## Impact

`PopKeys` (the ?123 and =\< layouts, which pages count as showing the number row), `NumberRowTest`; the in-progress `number-row` change's spec text. No settings or strings change.
