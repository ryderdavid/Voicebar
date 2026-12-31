# Spec Delta

## Purpose
Let users select an additional cloud recognizer for live keyboard dictation without changing existing choices.

## ADDED Requirements

### Requirement: Independent engine selection
Voicebar SHALL offer Soniox stt-rt-v6, Fish Audio transcribe-stream-2 and AirCaps aircaps-live-1 with separate protected credentials and checks.

#### Scenario: Upgrade
- **WHEN** settings are opened after upgrade
- **THEN** the prior selection or existing default remains active

#### Scenario: Missing credential
- **WHEN** a new engine lacks a valid key
- **THEN** identify that provider or use configured local fallback without silently substituting another cloud recognizer

### Requirement: Live transcription
Each new engine SHALL preview speech, replace revisions, and deliver final text once to existing cleanup.

#### Scenario: Revised partial and stop
- **WHEN** a draft changes before pause and the user stops after more speech
- **THEN** retain confirmed words and include the last finalized words exactly once

#### Scenario: Cancellation
- **WHEN** a cancelled session returns late text
- **THEN** ignore it and release the connection
