# issue-report Specification

## Purpose

Reporting a problem with Voicebar from the phone, so that it becomes an issue on GitHub.

## Requirements

### Requirement: The title of a report continued on GitHub ends at a whole word
When a report is continued on GitHub's new-issue page, the title SHALL be the report's first line. A first line longer
than 80 characters SHALL be shortened to at most 80, ending at a whole word followed by an ellipsis. The body SHALL
keep the whole report.

#### Scenario: A long first line
- **WHEN** the first line is longer than 80 characters
- **THEN** the title ends with a whole word and an ellipsis, and the body has the whole line

#### Scenario: A first line that fits
- **WHEN** the first line has 80 characters or fewer
- **THEN** the title is that line, without an ellipsis

#### Scenario: Nowhere to cut
- **WHEN** the first 80 characters have no space between words
- **THEN** the title is cut at the limit, not inside a character, and ends with an ellipsis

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
