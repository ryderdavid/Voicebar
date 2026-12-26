# Tasks

## 1. Silence never reaches on-device models

- [x] 1.1 `SpeechSpans`: speech marking with lead-in and tail over 512-sample windows; unit tests (pause, onset kept, tail kept)
- [x] 1.2 VoxLock runs only inside spans (reset at each span, flush at its end), silence emitted as silence of equal length; tests with a fake denoiser

## 2. VoxLock modes

- [x] 2.1 Mode pref (Automatic default / Always) and the need decision (noise floor, quieter speech) with tunables; tests (removed again in 11.4)
- [x] 2.2 Hot pause switch (off by default) using thermal status; tests
- [x] 2.3 Settings rows for both; render test still passes

## 3. Children's-voice filter removed

- [x] 3.1 Remove `ChildFilter`, `ChildVoices`, UI and tests; retire `child_filter_on`

## 4. Budget and housekeeping

- [x] 4.1 Per-dictation CPU per audio second in the log, warning above 0.5
- [x] 4.2 `VoicebarService.onDestroy` shuts down every executor it made; late work after destroy is dropped
- [x] 4.3 Decorative animations redraw at about 30 fps

## 6. Unused settings removed (voicebar-495c.1)

Each keeps the behaviour of its switch being off; its stored setting is forgotten once.

- [x] 6.1 Finish with AssemblyAI: finalizer, key, settings row; the stored key is deleted
- [x] 6.2 Extra care in messaging apps: held text and the one-minute cap
- [x] 6.3 Only my voice: the voiceprint gate and its speaker model (deleted from the phone); the voice sample VoxLock uses is kept, its page renamed
- [x] 6.4 Hold to send: reaching the mark or a flick sends
- [x] 6.5 Check the message before sending
- [x] 6.6 Backup carries the voice sample instead of the voiceprint

## 7. Cloud audio (voicebar-495c.2)

- [x] 7.1 `CloudStream`: silent gaps cut to about 0.3 s, a keep-alive in long pauses; unit tests
- [x] 7.4 Pauses up to 3 s sent whole; only longer ones cut (the 0.3 s cut lost soft words, voicebar-495c.18)
- [x] 7.2 Pause closes the connection, going on opens a new one, text kept in order; `Transcriber.hold` passed through VoxLock and the Parakeet fallback; unit tests
- [ ] 7.3 On the phone: a pause and resume with ElevenLabs keeps every word, and the log shows seconds sent vs heard

## 8. Gemini Transcribe Live (voicebar-495c.3)

- [x] 8.1 `GeminiLiveProtocol` and `GeminiLiveTranscriber`: setup, ~100 ms audio pieces, turns at pauses, one commit per turn; tests against a fake server
- [x] 8.2 `CloudStream` swaps the connection before the 10-minute limit; tests
- [x] 8.3 Engine choice (needs a Gemini key), usage at $0.384/h, Parakeet as backup
- [x] 8.4 Against the real service: setup accepted, words come back; a turn ends at `voiceActivity: ACTIVITY_END` (no `turnComplete`)

## 9. Gemini vs ElevenLabs (voicebar-495c.5, .6)

- [x] 9.1 80 corpus recordings through both, at real time, as the app sends them; report kept outside the repo
- [x] 9.2 Recommendation: Gemini about as accurate, fewer stray words from other voices; VoxLock a noisy-place switch with Gemini, Automatic with ElevenLabs; Gemini as default only after the "high demand" refusals prove rare
- [x] 9.3 SMART mode can't replace cleanup: drops words, rewrites the whole session each turn

## 11. Follow-ups from use (voicebar-495c.8, .9, .10)

- [x] 11.1 Each pause (about 0.6 s) is committed, so ElevenLabs writes the last word without waiting for End; the fallback splits its kept audio at those commits
- [x] 11.2 With Gemini as the engine: ElevenLabs Scribe takes over when Gemini refuses or fails, and Parakeet behind it with no connection
- [x] 11.3 The text a dictation was left as after hand fixes is saved beside its audio ("kept"), and the latest 5 fixes go to the online cleanup as examples
- [x] 11.4 VoxLock's Automatic mode removed: on or off by its switch (voicebar-495c.11)
- [x] 11.5 VoxLock back on two threads (voicebar-495c.20)
- [ ] 11.6 On the phone: a dictation of over 30 s logs well under 1 s of VoxLock work per second (so far: 0.64 on a 13 s dictation, 1.10.160)

## 10. Parakeet streaming build (measured, not shipped)

- [x] 10.1 Mac benchmark, 1 thread, 20 recordings: streaming 1.7 s of work per second of speech vs 0.28 for today's regular build (0.09 decoding once). Not shipped: it would make the heat worse.

## 5. Check on the phone

- [ ] 5.1 Install on the Fold8 and measure CPU per audio second before and after
