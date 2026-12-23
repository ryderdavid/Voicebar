## ADDED Requirements

### Requirement: Solarized palettes are rounding targets
With rounding on, a background close to Solarized Light's or Dark's SHALL give the matching Solarized palette with its blue accent, in place of a rounded hue. Text and icons SHALL reach 4.5:1 contrast. The system's light or dark SHALL decide which of the two is used, unless the keyboard follows the app's.

#### Scenario: Solarized Light app
- **WHEN** the sampled color is a Solarized cream and the keyboard is light
- **THEN** the surface is #FDF6E3 and the accent is blue, whatever accent was found on screen

#### Scenario: Solarized Dark app
- **WHEN** the sampled color is near #002B36 and the keyboard is dark
- **THEN** the surface is #002B36 and the accent is blue

#### Scenario: Other colors
- **WHEN** the sample is white, gray, or a tint outside those ranges
- **THEN** it rounds as before

#### Scenario: Rounding off
- **WHEN** rounding is switched off
- **THEN** Solarized backgrounds are treated like any other color
