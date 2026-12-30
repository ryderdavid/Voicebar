## ADDED Requirements

### Requirement: An empty reply to a short dictation types what was said
When a cleanup model finishes with an empty cleaned text for a dictation of at most eight words, Voicebar SHALL type the words as said without asking again, warning or using another model, and SHALL NOT remove anything from the field.

#### Scenario: Empty reply to a few words
- **WHEN** three words are dictated and the model replies with an empty cleaned text, naming words in the field as leftovers
- **THEN** the three words are typed after one request, and the field's words stay

#### Scenario: Empty reply to a longer dictation
- **WHEN** more than eight words are dictated and the model replies with an empty cleaned text
- **THEN** it is asked once more, as for any unusable reply
