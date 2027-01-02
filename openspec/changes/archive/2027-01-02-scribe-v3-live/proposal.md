## Why

ElevenLabs' Scribe v3 Live replaces Scribe v2 Realtime: same WebSocket, fewer errors. The owner wants dictation on it.
The speaker check, an experiment that sent each recording to ElevenLabs a second time to drop other voices, is no
longer wanted.

## What Changes

- ElevenLabs dictation uses `scribe_v3_live`.
- The cost estimate uses the current list prices: $0.22 an hour, and $0.05 more when keyterms are sent.
- **BREAKING** The speaker check is removed: its switch, its code and its second request.

## Capabilities

### New Capabilities

- `cloud-dictation`: the ElevenLabs model, what it is estimated to cost, and that a recording is heard once.

### Modified Capabilities

None.

## Impact

`voice/Transcriber.kt`, `voice/Usage.kt`, `voice/DictationController.kt`, `VoicebarService.kt`, `VoiceExperimentsUi.kt`,
strings, README and tests. `SpeakerCheck` and `RecordingBuffer` are deleted. The voice sample stays, for VoxLock.
Replaces the staged v2/v3 rollout planned in `speech-provider-rollout` (voicebar-7hf).
