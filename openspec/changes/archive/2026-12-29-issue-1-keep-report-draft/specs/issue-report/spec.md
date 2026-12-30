## ADDED Requirements

### Requirement: The text of a report is kept until it is sent
The sheet to file an issue SHALL keep its text when it is closed without sending, and SHALL show it again when it is
next opened, with the cursor at the end. The kept text SHALL stay on the phone and SHALL NOT be part of any backup.
Once the report is sent, or has been opened in GitHub's form, the kept text SHALL be removed.

#### Scenario: Closed by accident
- **WHEN** text is typed and the sheet is closed with the X, with back or by a tap outside it
- **THEN** the sheet shows the same text when it is opened again, with the cursor at the end

#### Scenario: Sent
- **WHEN** the report is sent
- **THEN** the sheet is empty when it is opened again

#### Scenario: No browser to continue in
- **WHEN** the phone isn't connected to a Mac and no browser can open GitHub's form
- **THEN** the text is kept

#### Scenario: Cleared by hand
- **WHEN** the text is deleted in the sheet and the sheet is closed
- **THEN** nothing is kept

#### Scenario: Backup
- **WHEN** a backup or a transfer to another phone is made while text is kept
- **THEN** the text isn't in it
