## ADDED Requirements

### Requirement: AI apps keep the final period
"In messaging apps" SHALL NOT apply in known AI apps, whatever their message box reports. "Everywhere" SHALL still apply in them.

#### Scenario: AI app's message box
- **WHEN** a dictation ends in a known AI app and only "In messaging apps" is on
- **THEN** its final period stays

#### Scenario: Messaging app
- **WHEN** a dictation ends in a messaging app with the same setting
- **THEN** its final period is dropped
