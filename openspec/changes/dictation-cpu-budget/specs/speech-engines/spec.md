## ADDED Requirements

### Requirement: Gemini Transcribe Live is a speech engine
Voicebar SHALL offer Gemini Transcribe Live (`gemini-transcribe-live-1`) as a cloud speech engine beside ElevenLabs and Parakeet, using the Gemini key. It SHALL use the Live API WebSocket in verbatim mode with the server's own activity detection off, send 16 kHz 16-bit PCM in pieces of about 100 ms, and pass the personal dictionary as custom vocabulary. The choice SHALL be unavailable until a Gemini key is saved.

#### Scenario: Choosing Gemini
- **WHEN** a Gemini key is saved and the user chooses Gemini Transcribe Live under speech
- **THEN** the next dictation streams to Gemini and the log says "speech on Gemini"

#### Scenario: No key
- **WHEN** no Gemini key is saved
- **THEN** the Gemini choice says it needs a key and can't be selected

### Requirement: Gemini turns end at pauses
A Gemini turn SHALL start with the first audio after a pause and end at a commit, at the end of the dictation, or when no audio has arrived for about 0.6 s. Each turn's text SHALL come back as one committed text. The keep-alive silence in a long pause SHALL not open a turn.

#### Scenario: A pause in speech
- **WHEN** the user stops talking mid-dictation
- **THEN** the words so far come back as committed text without waiting for the end

### Requirement: Long Gemini dictations survive the session limit
A Gemini connection SHALL be replaced with a new one at the first pause after 8.5 minutes, and regardless after 9 minutes 40 seconds, before the service's 10-minute limit. Words from the new connection SHALL come after the old connection's last words.

#### Scenario: A twelve-minute dictation
- **WHEN** the user dictates for twelve minutes with pauses
- **THEN** the dictation continues on a second connection and no words are lost or reordered

### Requirement: Gemini audio is counted in usage
Audio streamed to Gemini SHALL be added to the usage page at $0.384 an hour (input and output per-minute prices together), and the page SHALL list that rate. Parakeet SHALL take over from Gemini as it does for ElevenLabs when the connection fails.

#### Scenario: Usage after a Gemini dictation
- **WHEN** a one-minute Gemini dictation ends
- **THEN** the usage page shows a minute of audio sent and about $0.0064 for it
