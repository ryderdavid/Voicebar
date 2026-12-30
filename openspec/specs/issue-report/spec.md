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
