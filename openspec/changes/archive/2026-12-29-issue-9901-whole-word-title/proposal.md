## Why

On a phone that isn't connected to a Mac, a report is continued on GitHub's own form. Its title is the first line of
the report, cut after 80 characters: often in the middle of a word, and with nothing to show that it was shortened
(GitHub issue #9901).

## What Changes

- A first line that is too long for the title ends at a whole word, followed by an ellipsis.
- A first line that fits stays as it is. The body keeps the whole report, as before.

## Capabilities

### New Capabilities

- `issue-report`: adds the rule for the title. The rest of this capability is in the open change `issue-autofix`.

### Modified Capabilities

None.

## Impact

`report/Reports.kt` (`browser`) and its test. No setting, no new data, nothing on the typing path.
