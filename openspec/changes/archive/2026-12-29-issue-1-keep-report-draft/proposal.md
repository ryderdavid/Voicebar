## Why

What is typed in the "File an issue" sheet is gone as soon as the sheet closes: by a tap outside it, the X or back.
One stray tap costs the whole report (GitHub issue #1).

## What Changes

- Text in the sheet is kept when it closes, and is there again when the sheet is opened, with the cursor at its end.
- Sending the report removes it, so the sheet then starts empty.
- The kept text stays on the phone and out of backups.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `issue-report`: adds the rule for the draft.

## Impact

`report/ReportActivity.kt`, `report/Reports.kt` and a new test. No setting, and nothing on the typing path.
