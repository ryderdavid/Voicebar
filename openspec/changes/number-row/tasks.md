## 1. Setting

- [x] 1.1 `number_row` preference, default off, and a Number row switch on the settings Typing page (Look was split by settings-cleanup)

## 2. Layout

- [x] 2.1 Letters page: 1–0 row above q–p when on; top letter row drops its digit hints and holds
- [x] 2.2 Panel grows by one letter row and its gap; letters and the bottom row keep their size and place on every page
- [x] 2.3 Row-above-Space, swipe frame and one-handed keys count rows from the bottom, not from the top
- [x] 2.4 Grip keeps the panel edge under the finger with the row on

## 3. Holds and hints

- [x] 3.1 Digit holds: superscript, then fractions (number row and ?123, not the number pad)
- [x] 3.2 Top-row second symbols and accents keep a hint without a digit

## 4. Check

- [x] 4.1 Robolectric tests for rows, sizing, paging, holds, low taps, swipe and the grip
- [x] 4.2 Full unit suite and debug build pass
- [ ] 4.3 Check on the Fold8 (inner and cover screens), docked and floating
- [x] 4.4 Number keys 80% of a letter key's height (NUMBER_ROW_HEIGHT; voicebar-6j9m)
