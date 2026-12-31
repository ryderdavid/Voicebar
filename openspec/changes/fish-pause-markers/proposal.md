# Remove Fish Audio pause markers

## Why
Fish Audio writes `[pause]` into its transcripts, and Voicebar types it into the user's text (voicebar-olka).

## What Changes
- Remove bracketed pause markers from Fish drafts and final turns, before preview, cleanup and insertion.

## Impact
- Affected spec: live-trio
- Affected code: `voice/LiveSpeech.kt` (FishFrames)
