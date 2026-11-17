# Spec Delta

## Purpose

Decides whether a touch near the space bar is a space or the letter above it, and puts right the slips between them (a letter typed for a space, a space typed inside a word) as the user types.

## ADDED Requirements

### Requirement: Space is weighed by how likely the word is to end
On the letters page, in a field that takes suggestions, a touch in the border between space and the bottom-row letters SHALL be decided by both where it landed and how likely the word being typed is to end there. A touch in the middle of space SHALL always be a space, and a touch in the middle of a letter SHALL always be that letter. Without a word being typed, or in a field that takes no suggestions, the border SHALL be decided by position alone.

#### Scenario: Mid-word, a border touch is the letter
- **WHEN** the user has typed "ignor" and touches the upper edge of space below n
- **THEN** n is typed

#### Scenario: After a finished word, a border touch is space
- **WHEN** the user has typed "the" and touches the lower edge of b
- **THEN** a space is typed

#### Scenario: Middles are never moved
- **WHEN** the user touches the middle of space after "ignor", or the middle of b after "the"
- **THEN** a space, or b, is typed

#### Scenario: Password field
- **WHEN** the field is a password field
- **THEN** a border touch is decided by position alone

### Requirement: Run-together words are split on space
When the user finishes a word that is not a word (not listed and not one of the user's own words) and it reads as two listed words with one of b, n, v, c, m between them, the keyboard SHALL offer the two words as its correction and space SHALL put them in. Two listed words run together with nothing between them SHALL be split only when both are common words. A single-slip correction of the whole word SHALL win over a split. ⌫ straight after SHALL put back what was typed, and that word SHALL be left alone from then on.

#### Scenario: A letter above space typed for a space
- **WHEN** the user types "thebtyped" and space
- **THEN** the text reads "the typed "

#### Scenario: A missed space
- **WHEN** the user types "thetyped" and space
- **THEN** the text reads "the typed "

#### Scenario: Undo
- **WHEN** a split was made and the user presses ⌫ straight after
- **THEN** the text reads "thebtyped" again

#### Scenario: Real words are never split
- **WHEN** the user types "into" and space
- **THEN** the text reads "into "

### Requirement: A word broken by a stray space is joined on the next space
When the user types a space with a tap, then a second piece, and at least one of the two pieces is not a word while the two together (or with one of b, n, v, c, m in the space's place) make a listed word, the keyboard SHALL offer the joined word as its correction and space SHALL put it in place of both pieces. Two pieces that are both words SHALL never be joined. ⌫ straight after SHALL put back both pieces as typed.

#### Scenario: A space typed inside a word
- **WHEN** the user types "ig noring" and space
- **THEN** the text reads "ignoring "

#### Scenario: A space typed instead of a letter
- **WHEN** the user types "ig oring" and space
- **THEN** the text reads "ignoring "

#### Scenario: Two words stay two words
- **WHEN** the user types "a part" and space
- **THEN** the text reads "a part "

#### Scenario: Undo a join
- **WHEN** a join was made and the user presses ⌫ straight after
- **THEN** the text reads "ig noring" again

### Requirement: Space-slip fixes respect the field and the autocorrect switch
Splits and joins SHALL only be made where autocorrect acts: with autocorrect on, in fields that take suggestions and are not password, email, web address or search-only fields, and never on swiped words.

#### Scenario: Autocorrect off
- **WHEN** autocorrect is switched off and the user types "thebtyped" and space
- **THEN** the text reads "thebtyped "
