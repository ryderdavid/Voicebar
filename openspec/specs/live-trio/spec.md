# live-trio Specification

## Purpose
Let users select an additional cloud recognizer for live keyboard dictation without changing existing choices.

## Requirements

### Requirement: Independent engine selection
Voicebar SHALL offer Soniox stt-rt-v6, Fish Audio transcribe-stream-2 and AirCaps aircaps-live-1 with separate protected credentials and checks.

#### Scenario: Upgrade
- **WHEN** settings are opened after upgrade
- **THEN** the prior selection or existing default remains active

#### Scenario: Missing credential
- **WHEN** a new engine lacks a valid key
- **THEN** identify that provider or use configured local fallback without silently substituting another cloud recognizer

### Requirement: Account readiness
Voicebar SHALL distinguish authentication, credit and scope failures without exposing keys or provider payloads.

#### Scenario: Post-upgrade rejection
- **WHEN** Soniox returns a billing error after the socket opens
- **THEN** validation reports the credit issue rather than saving a working status

#### Scenario: Missing speech scope
- **WHEN** Fish denies speech write access
- **THEN** identify the required permission

#### Scenario: Optimized Fish connection
- **WHEN** a release is assembled
- **THEN** fail the build if the packaged Android MessagePack implementation or its reflective constructors are missing

### Requirement: Speech provider identity
The listening indicator SHALL display a recognizable one-color version of the active speech provider mark.

#### Scenario: Provider active
- **WHEN** Fish Audio, ElevenLabs, AirCaps or Soniox is listening
- **THEN** the existing icon slot shows that provider’s site mark in the current tint without an app tile or change in layout

#### Scenario: Fish Audio listening
- **WHEN** Fish is active
- **THEN** center its 30 by 13 dp waveform vertically at a left inset of 13 dp and keep live content clear of it

### Requirement: Live transcription
Each new engine SHALL preview speech, replace revisions, and deliver final text once to existing cleanup.

#### Scenario: Fish speaker metadata
- **WHEN** Fish returns numeric speaker markers in a draft or final turn
- **THEN** Voicebar SHALL remove the markers before displaying, cleaning or inserting text and SHALL request diarization and primary-speaker filtering for final turns without selecting a fixed speaker number

#### Scenario: Revised partial and stop
- **WHEN** a draft changes before pause and the user stops after more speech
- **THEN** retain confirmed words and include the last finalized words exactly once

#### Scenario: Cancellation
- **WHEN** a cancelled session returns late text
- **THEN** ignore it and release the connection
