# cloud-dictation Specification

## Purpose

Which ElevenLabs model dictation uses, what it is estimated to cost, and that a recording is heard only once.

## Requirements

### Requirement: ElevenLabs dictation uses Scribe v3 Live
Voicebar SHALL open ElevenLabs dictation sessions with the model `scribe_v3_live`, keeping manual commits, keyterms and
previous text.

#### Scenario: Starting a dictation
- **WHEN** a dictation starts on ElevenLabs
- **THEN** the session asks for `scribe_v3_live` with manual commits

### Requirement: The estimate uses the current price
Voicebar SHALL estimate Scribe v3 Live at $0.22 per hour of audio, and at $0.27 when keyterms were sent.

#### Scenario: Dictionary words are sent
- **WHEN** an hour of audio is streamed with keyterms
- **THEN** the estimate grows by $0.27

### Requirement: A recording is not sent again to tell voices apart
Voicebar SHALL NOT send a finished dictation to a second transcription to label speakers, and SHALL NOT offer a setting
for it.

#### Scenario: Finishing a dictation
- **WHEN** a dictation ends
- **THEN** the words heard live go to the cleanup, with no second transcription
