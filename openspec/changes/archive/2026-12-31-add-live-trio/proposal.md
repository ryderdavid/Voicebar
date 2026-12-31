## Why
Compare live dictation engines without changing keyboard workflow or existing defaults (voicebar-nu7p).

## What Changes
- Offer Soniox v6, Fish Audio Stream 2 and AirCaps Live-1 independently in existing engine and key settings.
- Preserve live previews, pause, stop, cleanup and optional local fallback.

## Capabilities
### New Capabilities
- `live-trio`: opt-in cloud recognizers and independent authentication.

### Modified Capabilities
None.

## Follow-up (voicebar-f4p8)
Report account and permission failures instead of treating an open socket as usable speech.

Preserve Android MessagePack support in optimized releases and check the packaged class before distribution.

Request primary-speaker filtering for final Fish dictation and hide speaker metadata throughout.

Use the official speech provider marks adapted to the existing monochrome listening indicator (voicebar-8d53).

Enlarge only the Fish listening mark to match the approved comparison (voicebar-lu4n).

## Impact
Voicebar Android settings, credential checks, streaming adapters, routing and usage attribution. No saved recording uploads or release.
