## ADDED Requirements

### Requirement: Number row on the symbol pages
With the number row on, the ?123 and =\< pages SHALL show the number row (1 2 3 4 5 6 7 8 9 0) at the top, the same size and in the same place as on the letters page, with the same digit holds. With the number row off, both pages MUST keep their usual four rows.

#### Scenario: Paging to =\<
- **WHEN** the number row is on and the user opens =\<
- **THEN** the page shows 1–0 above its three symbol rows, and tapping 7 types 7

#### Scenario: Number row off
- **WHEN** the number row is off and the user opens ?123
- **THEN** the page shows its usual four rows, 1–0 first

### Requirement: Symbol keys the size of letter keys
With the number row on, every row of keys above the bottom row on ?123 and =\< SHALL be the same height and in the same place as the letters page's row at that position, and the bottom row MUST stay as it is on every page.

#### Scenario: Paging keeps key sizes
- **WHEN** the number row is on and the user pages from the letters to ?123 and on to =\<
- **THEN** the digits, and each symbol row, are the height of the number row and the letter rows they replace, and Space does not move

### Requirement: ?123 with the number row
With the number row on, ?123 SHALL NOT repeat its digits: its rows from the top MUST be the number row; % = < > [ ] { } | \; @ # $ _ & - + ( ) /; then =\< * " ' : ; ! ? ⌫.

#### Scenario: ?123's rows
- **WHEN** the number row is on and the user opens ?123
- **THEN** the rows read 1234567890, %=<>[]{}|\, @#$_&-+()/, *"':;!? and the bottom row, and tapping % types %
