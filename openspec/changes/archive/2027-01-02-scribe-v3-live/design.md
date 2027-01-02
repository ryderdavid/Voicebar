## Decisions

- **v3 directly, without a model setting.** The owner asked for the switch, which replaces the earlier plan to keep v2
  as the default behind a gate. Parakeet still takes over when the cloud fails, where it is downloaded.
- **Same session settings.** Manual commits, English, at most 50 keyterms of 20 characters, and previous text with the
  first audio only. Turn prediction is not used: Voicebar decides when a dictation pauses and ends.
- **Keyterms are priced per session.** They cost extra only when sent. Hours already counted keep their old estimate.
- **The old switch's saved value is ignored.** Nothing reads it.

## Risks

- v3 may time its live text differently. A live check with synthetic speech compares both models before landing.
