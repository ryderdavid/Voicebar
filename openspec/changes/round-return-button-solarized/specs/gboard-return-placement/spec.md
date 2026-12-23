## ADDED Requirements

### Requirement: Only the button is drawn
In voice-key style, the way-back button SHALL draw a circle that covers Gboard's mic glyph and SHALL leave the rest of its window transparent. The whole key SHALL still take the tap.

#### Scenario: Gradient theme
- **WHEN** Gboard has a gradient or picture background
- **THEN** the background shows right up to the circle, with no square around it

### Requirement: The button appears promptly at a settled position
The button SHALL appear once two observations 100 ms apart agree, after a hold of at most 150 ms. Its position SHALL be checked again once Gboard has settled, and corrected if it was wrong. The fallback bubble SHALL wait 500 ms.

#### Scenario: Gboard opens in place
- **WHEN** Gboard's keys report a steady position from the start
- **THEN** the button starts to appear about 250 ms after Gboard does

#### Scenario: Early position was wrong
- **WHEN** the later check finds Gboard's mic somewhere else
- **THEN** the button leaves and reappears over the mic

#### Scenario: Suggestions replace the toolbar
- **WHEN** only the row's content changes
- **THEN** the button stays where it is
