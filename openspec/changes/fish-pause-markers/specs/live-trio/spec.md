## ADDED Requirements

### Requirement: Fish pause markers
Voicebar SHALL remove bracketed pause markers from Fish Audio drafts and final turns before displaying, cleaning or inserting text.

#### Scenario: Marker between words
- **WHEN** Fish returns `[pause]` between words or before punctuation
- **THEN** the text keeps normal spacing and punctuation without the marker

#### Scenario: Only a marker
- **WHEN** a turn holds nothing but pause markers
- **THEN** no text is added

#### Scenario: The spoken word
- **WHEN** the user dictates the word "pause"
- **THEN** the word stays in the text
