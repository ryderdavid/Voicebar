# Spec Delta

## Purpose

Says when the typing check (the online pass that fixes mistakes in typed sentences) starts after the user types, and how its model is chosen, so clear mistakes are fixed quickly without a request on every word.

## ADDED Requirements

### Requirement: An unknown word starts the check at once
When the user finishes a word with a space and that word is not a word (not listed and not one of the user's own words) and was not put right on the space, the typing check SHALL start without waiting for a pause in typing. Finished words that are words SHALL keep the existing timing: at once after a sentence's end, otherwise after a pause in typing.

#### Scenario: A clear typo mid-sentence
- **WHEN** the user types "I want to go hime " and keeps typing
- **THEN** the typing check starts right after the space, not after a pause

#### Scenario: Ordinary words
- **WHEN** the user types "I want to go " and keeps typing
- **THEN** no check starts until a sentence's end or a pause

#### Scenario: Fixed on the space
- **WHEN** the user types "thebtyped " and the space splits it into "the typed "
- **THEN** no immediate check starts for it

### Requirement: The check's model is chosen by measured speed and catches
The typing check SHALL use the fastest model and effort among those measured that catches at least as many of the reference mistakes as the current setting, measured on a fixed set of typed sentences with known mistakes. The set and the measured times and catches SHALL be kept with the project.

#### Scenario: A faster model keeps the catches
- **WHEN** the measurement shows a faster setting catches at least as many reference mistakes
- **THEN** the typing check uses that setting
