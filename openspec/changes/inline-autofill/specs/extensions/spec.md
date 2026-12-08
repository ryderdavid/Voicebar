# Spec Delta

## ADDED Requirements

### Requirement: Password manager suggestions in the strip

With the Password manager extension on and Android 11 or later, the keyboard SHALL ask the autofill service for inline suggestions and SHALL show the chips it returns over the tap keyboard's strip while the keyboard is up, in the service's order with pinned chips last. A tap on a chip SHALL be handled by the autofill service. With the extension off or before Android 11, the keyboard SHALL NOT ask, leaving the service's own menu.

#### Scenario: Signing in with 1Password

- **WHEN** the extension is on, 1Password is the autofill service, and Ryder opens the tap keyboard in a sign-in box
- **THEN** 1Password's login chips fill the strip, and tapping one fills the box

#### Scenario: Another box

- **WHEN** focus moves to a different box
- **THEN** the earlier box's chips are gone until the service answers for the new one

### Requirement: Code-backed built-in extensions

A manifest MAY name `"native"` code only when it is one of VoiceBar's own built-ins; such an extension needs no suggestions. A zip naming `"native"` SHALL be refused.
