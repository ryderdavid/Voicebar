## Why

On the Fold8 (2026-12-15) Voicebar was the phone's largest app CPU user: about 1.3 s of CPU for every second of dictation. Nearly all of it was VoxLock, which ran its model on every chunk of audio, silence included, on two threads, whether or not anything needed removing. With the screen on and other work going, that kept the big cores busy and the phone warm. The children's-voice filter ran alongside and never silenced anything.

## What Changes

- On-device voice models never see silence. Silero VAD (already bundled) marks speech; VoxLock runs only on speech plus a short lead-in and tail. Silence goes on as silence.
- Cloud recognizers get short pauses: each silent gap is cut to about 0.3 s (the lead-in and tail around speech), with 100 ms of silence every 5 s of a long pause to keep the connection open. ElevenLabs commits on our signal (manual commit), so it doesn't need to hear the whole pause. Fewer streamed seconds are billed.
- The pause button closes the cloud connection once its last words are in; going on opens a new one. Words from the new connection wait for the old one's last words, so the order holds.
- Gemini Transcribe Live becomes a third speech engine (with the Gemini key), to compare against ElevenLabs on accuracy, names and background voices.
- VoxLock is on or off by its switch alone (voicebar-495c.11 removed the Automatic mode, which turned it on mid-dictation and caused lag). When on, the model stays loaded between dictations as today (released after 3 idle minutes), so switching it on mid-dictation costs no load time. It runs on two threads: one was tried from 1.10.138 and took 0.92 s of work per second of speech, so long dictations fell behind (voicebar-495c.20).
- An optional switch, off by default: **Pause VoxLock when the phone is hot** (thermal status moderate or worse).
- The children's-voice filter is removed: setting, code, tests. Its preference is retired.
- Other settings Ryder doesn't use are removed with their code, each keeping its "off" behaviour: Finish with AssemblyAI, Extra care in messaging apps, Only my voice (the voiceprint filter; the voice sample VoxLock uses stays), Hold to send, and Check the message before sending.
- Each dictation logs CPU used per second of audio and warns above a budget.
- Housekeeping: the keyboard service shuts down all its worker threads on destroy; decorative animations (breathing glow, bobbing arrow, tip ring, polishing sweep) redraw at about 30 fps instead of every display frame.

Out of scope: changing recognizers or cloud services; the voiceprint gate's own logic; caching the VoxLock voice profile (sherpa-onnx 2.0.1 only takes a voice-sample path); restructuring DockView's per-frame layout.

## Capabilities

### New Capabilities
- `voice-filtering`: which on-device filters run on dictation audio, when, and within what CPU budget.

## Impact

- Code: `voice/VoiceFilter.kt`, `voice/VoxLock.kt`, new `voice/SpeechSpans.kt`, `VoiceExperimentsUi.kt`, `Prefs.kt`, `VoicebarService.kt`, `DockView.kt`, `voice/DictationController.kt`; removed `voice/ChildFilter.kt`, `voice/ChildVoices.kt` and their UI.
- Settings: new `voxlock_hot_pause`; `child_filter_on` and (later) `voxlock_mode` retired.
