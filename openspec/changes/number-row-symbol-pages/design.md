# Design

## Approaches

1. **Number row on the symbol pages (chosen).** ?123 and =\< get the number row on top, so they have the letters page's exact row count and the layout code sizes them the same way. Matches what Ryder asked for, and digits never move when paging.
2. **Shrink the panel on the symbol pages.** Keep four rows and drop the band on ?123 and =\<. Keys match, but the panel's top edge jumps on every page change and the suggestions strip moves; ruled out.
3. **Leave the band empty.** Keep the symbol rows at letter height and leave a blank strip on top. Wasted room and looks broken; ruled out.

## Decisions (autopilot calls, made without the owner)

- `PopKeys.numberRowShown` becomes true on LETTERS, NUMBERS and SYMBOLS whenever `numberRow` is on. `layout()` already sizes a first row at `NUMBER_ROW_HEIGHT` and the rest at letter height when it is true, so no geometry changes are needed.
- =\< with the row on: `NUMBER_ROW` then its three existing rows.
- ?123 with the row on: its own 1–0 row *is* the number row, so a duplicate would waste a row. The q–p row gets `%=<>[]{}|\` (ten keys, the same count as q–p), chosen as the most-typed marks otherwise only on =\< (% for prices, = < > for maths, brackets and braces, | \ for code and paths). The @#$… and *"'… rows stay, landing under a–l and z–m where the same marks are the letters' holds.
- The number row's keys on the symbol pages are plain digit keys (`chars(NUMBER_ROW)`), so the existing `DIGIT_HOLDS` apply and a tap keeps the symbol page up, as ?123's digits already did.
- The number pad (PAD), cursor pad and emoji panel are untouched.

## Left to the builder

Nothing; the existing number-row tests that asserted four rows on ?123/=\< with the row on are updated to the new behaviour.
