## Decisions

**A list of packages.** Android has no category for AI apps, so they are listed, as messaging apps are. A prefix covers one app's several builds.

**A separate check.** `isChat` also feeds the auto-listen guard, whose behaviour in AI apps should stay as it is. Millennial mode uses `isMessaging`: a chat that isn't an AI app.

## Limits

An AI site open in a browser can't be told from any other site.
