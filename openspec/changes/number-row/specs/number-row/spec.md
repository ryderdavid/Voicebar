## ADDED Requirements

### Requirement: Number row setting
The keyboard settings SHALL offer a switch labelled Number row. It MUST be off by default and its choice MUST be remembered.

#### Scenario: Fresh install
- **WHEN** someone opens the keyboard without having changed the setting
- **THEN** the letters page shows no number row

#### Scenario: Turning it on
- **WHEN** the user turns Number row on and next opens the keyboard
- **THEN** the letters page shows 1 2 3 4 5 6 7 8 9 0 in a row above q w e r t y u i o p

### Requirement: Number row keys
With the number row on, tapping a key in the row SHALL type its digit, and the keys MUST look like the other character keys.

#### Scenario: Typing a digit
- **WHEN** the user taps 7 on the number row
- **THEN** 7 is typed and the keyboard stays on the letters page

### Requirement: Number row only on the typing pages
The number row SHALL appear on the letters page and, as the number-row-symbol-pages change specifies, on ?123 and =\<. The cursor pad, the emoji panel and the number pad MUST NOT show it.

#### Scenario: Opening the cursor pad
- **WHEN** the number row is on and the user opens the cursor pad
- **THEN** the cursor pad shows no number row

### Requirement: Height with the number row
Turning the number row on SHALL make the keyboard taller by one letter row and the gap under it, at any set keyboard height. The letter keys and the bottom row MUST keep the size they have with the row off, and Space and the page key MUST stay in the same place on every page. The keyboard height setting and the handle's grip MUST keep setting the height without the number row, and while the grip is dragged the keyboard's top edge MUST follow the finger.

#### Scenario: Letters keep their size
- **WHEN** the number row is turned on
- **THEN** the keyboard grows upward by one row and every letter key is the same size as before

#### Scenario: Paging keeps Space put
- **WHEN** the number row is on and the user switches between the letters and ?123
- **THEN** Space and the ?123/ABC key stay the same size and place

#### Scenario: Resizing with the grip
- **WHEN** the number row is on and the user drags the handle's grip up
- **THEN** the keyboard's top edge stays under the finger

### Requirement: Digit holds
Holding a digit key on the number row or the ?123 page SHALL offer its superscript first, then the fractions it starts, as Gboard does: 1 ¹ ½ ⅓ ¼ ⅛; 2 ² ⅔; 3 ³ ¾ ⅜; 4 ⁴ ⅘; 5 ⁵ ⅝; 6 ⁶; 7 ⁷ ⅞; 8 ⁸; 9 ⁹; 0 ⁰ ⁿ ∅. Letting go without sliding MUST type the superscript. The number pad for number fields MUST keep digits without holds.

#### Scenario: Hold 1
- **WHEN** the user holds 1 on the number row and lets go without sliding
- **THEN** ¹ is typed

#### Scenario: Slide to a fraction
- **WHEN** the user holds 1 and slides to ½
- **THEN** ½ is typed

### Requirement: Top letter row with the number row up
With the number row up, the top letter row SHALL NOT hint or offer its digits on hold. q, r, t and p MUST still offer / ~ ` ° on hold and show it as their hint, and vowels MUST keep their accents. The rows below MUST keep their symbol holds and hints.

#### Scenario: Holding q
- **WHEN** the number row is on and the user holds q and lets go
- **THEN** / is typed

#### Scenario: Holding w
- **WHEN** the number row is on and the user holds w
- **THEN** no choices open and w is typed

### Requirement: Typing aids unchanged by the number row
With the number row on, swipe typing, the low-tap rescue for letters just above Space, and tap correction among letters SHALL work as they do with it off. The number row's keys MUST NOT start a swipe.

#### Scenario: Swiping a word
- **WHEN** the number row is on and the user swipes across the letters
- **THEN** the swipe is decoded over all 26 letters as usual

#### Scenario: Low tap under b
- **WHEN** the number row is on and the user taps just below b, above Space
- **THEN** b is typed
