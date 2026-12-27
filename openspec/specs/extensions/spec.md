# extensions Specification

## Purpose

What VoiceBar\'s extensions offer in the keyboard, and what they may read and keep.

## Requirements

### Requirement: Passcodes from notifications

With the Passcodes extension on and notification access given, the keyboard SHALL pick one-time codes out of new notifications and SHALL offer the newest in the tap keyboard's strip, named for the app it came from, for five minutes or until it is typed. Only a tap SHALL type it. With the extension off, the keyboard SHALL NOT read any notification's contents.

#### Scenario: A texted code

- **WHEN** a text with a one-time code arrives while a sign-in page's code box is open on the tap keyboard
- **THEN** the strip shows the code, and tapping it types the code

#### Scenario: A box per digit

- **WHEN** the form has one box for each digit and moves the cursor on as each fills
- **THEN** a tap fills them in order

#### Scenario: Not a code

- **WHEN** a notification has a price, a date, a phone number, an order number or a promo code
- **THEN** nothing is offered

### Requirement: Passcodes stay in memory

Codes and the text of notifications SHALL NOT be saved, logged, put on the clipboard, learned from or sent to any service.

#### Scenario: After typing a code

- **WHEN** a caught code has been typed
- **THEN** it is in the box and nowhere else: not in the app's log, its files or the clipboard

### Requirement: Codes hidden by Android

When Android has hidden a notification's contents from the keyboard, the extension's page SHALL say so and SHALL show how to allow it.

#### Scenario: Hidden codes

- **WHEN** the adb permission hasn't been given on Android 15 or later
- **THEN** the page says Android hides codes, and a tap copies the command that allows them
