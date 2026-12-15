# Tasks

## 1. Silence never reaches on-device models

- [x] 1.1 `SpeechSpans`: speech marking with lead-in and tail over 512-sample windows; unit tests (pause, onset kept, tail kept)
- [x] 1.2 VoxLock runs only inside spans (reset at each span, flush at its end), silence emitted as silence of equal length; tests with a fake denoiser

## 2. VoxLock modes

- [x] 2.1 Mode pref (Automatic default / Always) and the need decision (noise floor, quieter speech) with tunables; tests
- [x] 2.2 Hot pause switch (off by default) using thermal status; tests
- [x] 2.3 Settings rows for both; render test still passes

## 3. Children's-voice filter removed

- [x] 3.1 Remove `ChildFilter`, `ChildVoices`, UI and tests; retire `child_filter_on`

## 4. Budget and housekeeping

- [x] 4.1 Per-dictation CPU per audio second in the log, warning above 0.5
- [x] 4.2 `VoicebarService.onDestroy` shuts down every executor it made; late work after destroy is dropped
- [x] 4.3 Decorative animations redraw at about 30 fps

## 5. Check on the phone

- [ ] 5.1 Install on the Fold8 and measure CPU per audio second before and after
