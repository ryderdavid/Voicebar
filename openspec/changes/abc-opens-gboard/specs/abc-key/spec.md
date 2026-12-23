## ADDED Requirements

### Requirement: Tap for Gboard, hold for Voicebar's keyboard
Unless the user has chosen otherwise in Settings, a tap on ABC SHALL hand the field to Gboard, and a hold SHALL open Voicebar's keyboard.

#### Scenario: Tap
- **WHEN** the user has made no choice and taps ABC
- **THEN** the field switches to Gboard

#### Scenario: Hold
- **WHEN** the user has made no choice and holds ABC
- **THEN** Voicebar's keyboard opens

### Requirement: The user's choice wins
A choice made under "Tapping ABC opens" SHALL be kept, and a hold MUST always give the other keyboard.

#### Scenario: Voicebar's keyboard chosen
- **WHEN** the user has chosen Voicebar's keyboard for a tap
- **THEN** a tap opens Voicebar's keyboard and a hold switches to Gboard
