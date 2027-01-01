## ADDED Requirements

### Requirement: A cleanup adds nothing that wasn't said
The text typed for a dictation SHALL NOT contain details or numbers a cleanup model added. When a reply adds them, the
dictation SHALL be typed as heard, without another request.

#### Scenario: An invented number
- **WHEN** "I'll call you back soon" is cleaned to "I'll call you back in about 20 minutes"
- **THEN** "I'll call you back soon" is typed

#### Scenario: An invented detail
- **WHEN** the reply has a longer phrase in place of a few words, with words that were not said and don't sound like them
- **THEN** the dictation is typed as heard

#### Scenario: Ordinary cleanup
- **WHEN** the reply fixes a misheard name, writes a number word as digits, joins or splits a word, or adds a small joining word
- **THEN** the cleaned text is typed

### Requirement: Only real hand fixes become examples
A hand fix SHALL be used as a cleanup example only when most of its words are those of the dictation. Saved examples that
don't meet this SHALL be removed when they are read.

#### Scenario: Other text beside the dictation
- **WHEN** the text found in the field is mostly words that weren't in the dictation
- **THEN** it isn't remembered, and one saved earlier no longer reaches the cleanup
