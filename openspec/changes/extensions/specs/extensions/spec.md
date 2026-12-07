# Spec Delta

## Purpose

Let small, declarative extensions add suggestions to the keyboard, switched on and off from Settings and added from zip files.

## ADDED Requirements

### Requirement: Declarative extensions from zip files

The app SHALL install an extension from a zip containing `plugin.json` (and optionally `README.md`) at its root or in one folder, and SHALL NOT load or run any code from it. A zip that is too large, lacks `plugin.json`, or has an invalid manifest SHALL be refused with the reasons listed. An id matching a built-in extension SHALL be refused; an id already installed SHALL be replaced, keeping its settings and remembered answers.

#### Scenario: A zip made by compressing a folder on a Mac

- **WHEN** the zip holds `my-ext/plugin.json`, `my-ext/README.md` and `__MACOSX/` entries
- **THEN** the extension installs, switched off, and its page opens

#### Scenario: A broken manifest

- **WHEN** `plugin.json` has no suggestions, an invalid id or a template naming an unknown setting
- **THEN** nothing is installed and every problem is shown

### Requirement: Extensions page

Settings SHALL have a top-level Extensions page listing built-in and installed extensions, each with an on/off switch and a page for its description, settings, remembered answers and, when it asks a model, the question it sends and to which service. Installed extensions SHALL be removable; built-in ones only switched off.

#### Scenario: Turning the email extension on

- **WHEN** Ryder switches on Reverse-domain email and enters `ryderdavid.com`
- **THEN** its page opens because the domain is still empty, its row reads "Tap to set up: Your email domain", and once the domain is entered email boxes start offering addresses

#### Scenario: Copying for the password manager

- **WHEN** a suggestion marked `copy` is tapped in
- **THEN** it is typed into the box and also put on the clipboard

### Requirement: Suggestions in matching fields

An enabled extension's suggestion SHALL appear in the strip in fields of its kinds, never in password fields or browsers, while the text before the cursor is empty or a prefix of it and nothing follows the cursor. Only a tap SHALL put it in, replacing the typed prefix with the whole suggestion.

#### Scenario: Signing up in the DoorDash app

- **WHEN** the email box opens in `com.dd.doordash` with the domain set
- **THEN** the strip offers `com.doordash@ryderdavid.com` across its width, and a tap types it

#### Scenario: Space in an email box

- **WHEN** the suggestion is showing and Space is tapped
- **THEN** a space goes in and the suggestion is not inserted

### Requirement: One address per company

A lookup's value for an app SHALL be locked the first time a suggestion using it is inserted and SHALL NOT change afterwards unless edited or forgotten on the extension's page. Without a locked or saved value, the app SHALL ask the lookup's model at most once per app per process, wait up to 3 seconds for it, and otherwise use the fallback. An answer failing `expect` SHALL be ignored.

#### Scenario: No network the first time

- **WHEN** the model can't be reached and the fallback `dd.com` is inserted
- **THEN** that app keeps `com.dd@…` from then on, even once the network is back
