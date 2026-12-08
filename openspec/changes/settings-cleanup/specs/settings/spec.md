# Spec Delta

## ADDED Requirements

### Requirement: Short settings pages

Each settings page SHALL hold one subject, with summaries of at most two lines and longer explanations in a footnote drawn with their group.

#### Scenario: Typing settings

- **WHEN** Ryder opens Typing
- **THEN** it shows only how VoiceBar's keyboard types (ABC, swipe, autocorrect, correction style, language model, millennial mode), not the bar or Gboard

### Requirement: Sensible fixed defaults

Settings that are almost never changed SHALL NOT be shown; their behaviour SHALL be the former default (on), or decided by the app (the keyboard's height by its handle).

#### Scenario: Parakeet fallback

- **WHEN** Parakeet is downloaded and ElevenLabs can't be reached
- **THEN** Parakeet carries on, with no switch for it

## REMOVED Requirements

### Requirement: Tiered bar colours

Never selectable; removed.
