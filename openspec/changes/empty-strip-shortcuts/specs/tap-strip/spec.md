# Spec Delta

## ADDED Requirements

### Requirement: Shortcut row keys in an empty field's strip

When the field has no text before or after the cursor and nothing is selected, the tap keyboard's strip SHALL show the voice bar's shortcut row keys chosen in Settings, in the bar's order, one equal cell each, even if the row is hidden from the bar. A tap SHALL do what the bar's key does; a key that cannot act SHALL be dimmed and ignore taps. Space and its flick SHALL NOT trigger a key. They SHALL NOT show once there is text, in a password field, or while an extension suggestion is offered.

#### Scenario: Pasting into an empty box

- **WHEN** Ryder opens the tap keyboard on an empty box with text on the clipboard
- **THEN** the strip shows Select all, Cut, Copy, Paste, Undo and the filter, Cut and Copy dimmed, and tapping Paste pastes

#### Scenario: Custom keys

- **WHEN** the shortcut row is set to filter, last dictation, undo and hidden from the bar
- **THEN** an empty field's strip shows Last dictation, Undo, Filter, and tapping Last dictation types it again

## REMOVED Requirements

### Requirement: Clip, last dictation and emoji cells in an empty field's strip

Replaced by the shortcut row keys.
