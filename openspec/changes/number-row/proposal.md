## Why

Typing a number on Voicebar's keyboard takes a hold on the top letter row or a trip to ?123. People who type digits often (codes, prices, times, addresses) want Gboard's optional number row: 1 to 0 always there above the letters.

## What Changes

- A new **Number row** switch in the keyboard settings, off by default.
- With it on, the letters page shows a row of 1 2 3 4 5 6 7 8 9 0 above q–p. The keyboard grows by that one row, so the letter keys and the bottom row keep their size and place.
- The number row is on the letters page only. ?123, =\< and the cursor and emoji panels keep the taller panel, so Space and ?123/ABC never move when paging.
- Holding a digit offers Gboard's alternates: its superscript, then the fractions it starts (1 → ¹ ½ ⅓ ¼ ⅛, 2 → ² ⅔, 3 → ³ ¾ ⅜, 4 → ⁴ ⅘, 5 → ⁵ ⅝, 7 → ⁷ ⅞, 0 → ⁰ ⁿ ∅; 6, 8, 9 their superscript). The same holds work on ?123's digits.
- With the number row up, the top letter row no longer hints or holds its digits; q, r, t and p keep their second symbol (/ ~ ` °) as the key's hint, and vowels keep their accents.
- Dragging the handle to resize keeps the panel's edge under the finger with the row on.
- Out of scope: hint labels on the number row keys, a number row on the number pad for number fields, a separate height setting for the number row, and layouts other than QWERTY.

## Capabilities

### New Capabilities
- `number-row`: the optional number row on the keyboard's letters page, its setting, its holds, and how the keyboard's height and other pages make room for it.

### Modified Capabilities
<!-- none -->

## Impact

`PopKeys` (letters layout, row sizing, digit holds, hints, grip), `DockView` (panel height), `Prefs` (`number_row`), the settings Typing page and strings; unit tests.
