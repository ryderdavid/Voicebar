## ADDED Requirements

### Requirement: The app asks before updating
A push about a newer version SHALL show a notification that asks whether to update. Nothing SHALL be downloaded before
the owner says yes.

#### Scenario: A newer version
- **WHEN** a push names a version newer than the installed one
- **THEN** a notification offers Update and Later

#### Scenario: Switched off
- **WHEN** a push arrives after news of releases was switched off
- **THEN** nothing is shown

#### Scenario: Not newer
- **WHEN** a push names the installed version or an older one
- **THEN** nothing is shown

### Requirement: Updates come only from Voicebar's releases
The app SHALL download only from the repository's releases, whatever the push contains.

#### Scenario: A strange version
- **WHEN** a push has a version that isn't three numbers
- **THEN** it is ignored

### Requirement: The way back after an update
If Android switched to another keyboard during the update, the app SHALL show a notification that leads back.

#### Scenario: Keyboard switched
- **WHEN** an update was installed and Voicebar is no longer the chosen keyboard
- **THEN** a notification opens the keyboard setup
