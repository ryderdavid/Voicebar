## Why

Voicebar decides how a text box opens app by app: the user's rules in Settings › Apps, and built-in suggestions (search opens the tap keyboard; messaging, email, notes and AI assistants open the voice bar). In use, that makes the keyboard change by itself from app to app. Ryder wants it to stay the way he left it. Bead: voicebar-1163.

## What Changes

- **BREAKING**: per-app opening modes are gone: the Settings › Apps page, the saved per-app choices, and the built-in suggestions.
- A text box in any app opens in the mode Voicebar was last in: its tap keyboard, or the voice bar.
- A box for numbers still opens the number pad, which doesn't change the remembered mode.
- Instant Listen (Settings › Voice typing) stays, and applies the same way in every app.

Out of scope: what ABC does (tap for Voicebar's keyboard, hold for Gboard), Gboard's way-back button, and Instant Listen's own choices.

## Capabilities

### New Capabilities
- `field-opening`: which mode a text box opens in, and when it listens by itself.

### Modified Capabilities
<!-- none -->

## Impact

`AppModes` becomes `FieldOpening`; `AppsUi` is deleted; `VoicebarService`, `SettingsActivity`, strings and the manifest's home-screen query. Supersedes voicebar-4ok (per-app choice in the bar's menu).
