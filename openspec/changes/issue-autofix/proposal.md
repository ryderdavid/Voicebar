## Why

Reporting a keyboard problem means leaving the app, writing an issue and starting an agent by hand. The
owner wants to swipe up from comma, say what's wrong, and later be asked whether to install the fix.
Bead: voicebar-e4q6.

## What Changes

- Hold comma and slide up: a sheet to file an issue. Letting go without sliding still opens the menu.
- The sheet shows the text as it will be published, with personal details taken out, before it is sent.
- A listener on the owner's Mac takes out personal details a second time and files the GitHub issue.
- A GitHub Actions job checks that the issue is the owner's and wakes the Mac.
- The Mac has Opus in pi fix it in a goal loop, with OpenSpec and Beads. GPT Astra and Gemini Neon review
  the result. A failed check goes back to Opus until everything passes.
- Green work is merged into main and released on GitHub.
- Voicebar gets a push notification and asks whether to update.

## Capabilities

### New Capabilities
- `issue-report`: writing, redacting and sending a report from the keyboard.
- `issue-autofix`: from a filed issue to a published release, unattended.
- `app-updates`: being told about a release and installing it.

### Modified Capabilities
<!-- none -->

## Out of scope

- Fixing issues filed by other people. The repository is public; their issues never start an agent.
- Changing the pipeline itself, the workflows or the signing setup from an unattended fix.
- Sending logs, dictations or typed text with a report.

## Impact

`PopKeys`, a new `report` and `updates` package, Firebase Cloud Messaging as a new dependency,
`tools/autofix/`, `.github/workflows/autofix.yml`, a LaunchAgent and a Funnel port on the Mac Studio.
