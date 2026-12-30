## ADDED Requirements

### Requirement: Sliding up from comma files an issue
Holding comma and sliding up SHALL open the report sheet. Letting go without sliding SHALL still open the menu.

#### Scenario: Up
- **WHEN** comma is held and the finger slides up and lets go
- **THEN** the report sheet opens and no comma is typed

#### Scenario: No slide
- **WHEN** comma is held and let go in place
- **THEN** the menu opens

### Requirement: Personal details are taken out before publishing
The report SHALL have personal details replaced on the phone, shown as they will be published, and again on
the Mac before the issue is created. A report whose second check can't run SHALL wait unpublished.

#### Scenario: An address in the text
- **WHEN** a report contains an email address and a phone number
- **THEN** the sheet and the issue show placeholders in their place

#### Scenario: What goes along
- **WHEN** the sheet is open
- **THEN** it shows the versions, phone model and screen size that are published with the text

#### Scenario: The second check fails
- **WHEN** the model for the second check doesn't answer
- **THEN** no issue is created and the report is tried again later

### Requirement: A report isn't lost or filed twice
A report that can't be sent SHALL be kept and sent when there is a connection, and SHALL become one issue only.

#### Scenario: Offline
- **WHEN** a report is sent without a connection
- **THEN** it is kept and sent later

#### Scenario: Sent twice
- **WHEN** the same report arrives twice
- **THEN** one issue exists

### Requirement: Phones without a connection to the owner's Mac
Without that connection the sheet SHALL open GitHub's new-issue page with the redacted text.

#### Scenario: Someone else's phone
- **WHEN** a report is sent on a phone that isn't connected
- **THEN** the browser opens with the redacted text filled in
