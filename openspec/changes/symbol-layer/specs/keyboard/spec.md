# Spec Delta

## ADDED Requirements

### Requirement: Symbol pages

On the ?123 and =\< pages, tapping a symbol or digit SHALL type it and keep the page. Space SHALL type a space and return to the letters. An apostrophe (' or ’) SHALL type it and return to the letters. Sliding from a page key to a key SHALL type that key and return: to the letters for a symbol, to the starting page for a digit. ABC SHALL return to the letters.

#### Scenario: A run of symbols

- **WHEN** Ryder taps ?123, then "(", "5", ")"
- **THEN** all three are typed and ?123 is still up

#### Scenario: Space after symbols

- **WHEN** Ryder types "!?" on ?123 and taps space
- **THEN** the space is typed and the letters are back

#### Scenario: A contraction

- **WHEN** Ryder types "don", taps ?123 and taps '
- **THEN** the apostrophe is typed and the letters are back for "t"
