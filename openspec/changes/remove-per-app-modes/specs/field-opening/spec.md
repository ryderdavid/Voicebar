## ADDED Requirements

### Requirement: Opens in the last mode used
A text box SHALL open in the mode Voicebar was last in, its tap keyboard or the voice bar, whichever app the box is in. The app MUST NOT affect the mode.

#### Scenario: Keyboard last, then a messaging app
- **WHEN** the user last typed on Voicebar's keyboard and opens a text box in a messaging app
- **THEN** Voicebar's keyboard opens

#### Scenario: Voice bar last, then a search box
- **WHEN** the user last put the keyboard away and opens a home-screen search box
- **THEN** the voice bar opens

### Requirement: Number boxes don't change the mode
A box for numbers SHALL open the number pad and never listen by itself, and MUST NOT change the remembered mode.

#### Scenario: A code box between two messages
- **WHEN** the voice bar was last used, and the user opens a box for a code and then an ordinary text box
- **THEN** the code box opens the number pad and the ordinary box opens the voice bar

### Requirement: Instant Listen is the same in every app
Listening by itself SHALL follow only the Instant Listen setting and its safeguards, and MUST NOT happen when the tap keyboard opens.

#### Scenario: Instant Listen with the keyboard last used
- **WHEN** Instant Listen is on and the tap keyboard was last used
- **THEN** the keyboard opens and Voicebar does not start listening
