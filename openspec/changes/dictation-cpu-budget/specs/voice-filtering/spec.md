# Spec Delta

## Purpose

Which on-device filters run on dictation audio, when they run, and how much CPU a dictation may cost.

## ADDED Requirements

### Requirement: On-device voice models skip silence
VoxLock SHALL process only audio that the speech detector marks as speech, plus a lead-in of up to 128 ms before it and a tail of about 320 ms after it. Audio between those spans SHALL reach the recognizer as silence of the same length, without passing through those models.

#### Scenario: A pause mid-dictation
- **WHEN** the user stops talking for two seconds while VoxLock is running
- **THEN** VoxLock processes no audio after the tail, and the recognizer receives two seconds of silence

### Requirement: Cloud recognizers get short pauses
Audio sent to a cloud recognizer SHALL keep each stretch of speech with a lead-in of about 96 ms and a tail of about 224 ms; the rest of a silent gap SHALL be dropped, except 100 ms of silence for every 5 s dropped, so the connection stays open. If the speech detector can't load, all audio SHALL be sent.

#### Scenario: A long pause
- **WHEN** the user stops talking for two seconds while dictating with ElevenLabs
- **THEN** about 0.3 s of that pause is sent, and the log at the end says how many seconds were sent out of how many heard

### Requirement: The pause button closes the cloud connection
Pausing dictation SHALL send no audio and SHALL finish the open cloud connection, so its last words still arrive. Going on SHALL open a new connection. Text from the new connection SHALL reach the dictation only after the old connection's last text, and finishing while paused SHALL open no new connection.

#### Scenario: Pause and go on
- **WHEN** the user pauses mid-sentence and resumes ten seconds later
- **THEN** the first connection's last words arrive, no audio is sent during the pause, and a new connection carries the rest

#### Scenario: The start of a word is kept
- **WHEN** speech begins after silence
- **THEN** the lead-in before the first speech window goes through VoxLock with the speech

### Requirement: VoxLock runs automatically by default
With VoxLock on and its mode Automatic, VoxLock SHALL run only after the dictation has shown background noise louder than a set fraction of the user's speaking level, or speech quieter than the user's speaking level (another voice); once started it SHALL keep running until the dictation ends. Before that, audio SHALL pass through unchanged. With the mode Always, VoxLock SHALL run on all speech from the start. In both modes the model SHALL be loaded at the start of each dictation (or kept from the last one).

#### Scenario: Quiet room
- **WHEN** the user dictates alone in a quiet room with mode Automatic
- **THEN** VoxLock never runs and the log says it was not needed

#### Scenario: TV in the background
- **WHEN** a television plays quieter than the user's voice
- **THEN** VoxLock starts running within about a second of it being heard

### Requirement: VoxLock can pause when the phone is hot
With "Pause VoxLock when the phone is hot" on (off by default), VoxLock SHALL not run while the phone's thermal status is moderate or worse, and audio SHALL pass through unchanged meanwhile.

#### Scenario: Hot phone
- **WHEN** the switch is on and the thermal status is moderate
- **THEN** VoxLock does not run and the log says it paused for heat

### Requirement: Dictation CPU is logged against a budget
At the end of each dictation the keyboard SHALL log the process CPU time per second of audio, and SHALL log a warning when it exceeds 0.5.

#### Scenario: Over budget
- **WHEN** a 10 s dictation used 7 s of CPU
- **THEN** the log carries a warning with 0.70 s per second

## REMOVED Requirements

### Requirement: Children's voices are filtered out
**Reason**: It never silenced anything in use and cost CPU on every chunk.
**Migration**: The setting disappears; a saved "on" is retired and ignored.
