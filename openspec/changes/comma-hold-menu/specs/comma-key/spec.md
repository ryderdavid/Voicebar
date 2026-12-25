## ADDED Requirements

### Requirement: Comma opens the menu on hold and emoji on a left swipe
On the letters page, holding comma and letting go SHALL open the keyboard's menu. Swiping left from comma SHALL open the emoji panel, whether or not the hold has fired. A tap SHALL type a comma. Neither gesture SHALL type one.

#### Scenario: Hold and release
- **WHEN** comma is held without sliding and released
- **THEN** the menu opens

#### Scenario: Hold, then slide left
- **WHEN** the finger slides left after the hold and lifts
- **THEN** the emoji panel opens

#### Scenario: Quick swipe left
- **WHEN** the finger swipes left from comma before the hold fires
- **THEN** the emoji panel opens

#### Scenario: Slide down
- **WHEN** the finger slides down after the hold and lifts
- **THEN** nothing opens

#### Scenario: What is shown
- **WHEN** the hold fires
- **THEN** one pill above the key shows emoji on the left and a lit three-line menu icon over the key
