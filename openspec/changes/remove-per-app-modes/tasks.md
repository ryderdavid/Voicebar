## 1. Remove per-app modes (voicebar-1163)

- [x] 1.1 Replace `AppModes` with `FieldOpening`: last mode, number boxes and Instant Listen only
- [x] 1.2 Use it in `VoicebarService`; drop the home-screen lookup and its manifest query
- [x] 1.3 Delete Settings › Apps, its row and its strings
- [x] 1.4 Tests for the opening rules; full unit tests and a debug build pass
