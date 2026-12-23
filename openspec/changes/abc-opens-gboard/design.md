## Decisions

- **Change the default, not the code.** `DockView.abc` already supports both ways round, with tests.
- **Keep an explicit choice.** `abc_tap` is stored only when picked in Settings, so an update never overrides one.

## Risks

- While dictating, a tap on ABC now finishes the dictation and goes to Gboard, and listening doesn't resume by itself. Holding ABC gives the old pause-and-resume.
- If Gboard isn't turned on, a tap shows the existing message about it; a hold still opens Voicebar's keyboard.
