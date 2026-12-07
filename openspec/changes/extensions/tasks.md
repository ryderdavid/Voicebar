# Tasks

## 1. Format

- [x] 1.1 Manifest parsing and validation with listed problems; template rendering and filters; field classification.
- [x] 1.2 Zip install: root or one folder, size limit, refuses built-in ids, replaces installed ones.

## 2. Lookups

- [x] 2.1 Per-app store with lock on insert; one model question per app per process with a 3 s limit; `expect` checks; fallback.
- [x] 2.2 App facts: name, proven link domains, guess from the app ID, browser detection.

## 3. Keyboard

- [x] 3.1 `EXTENSION` strip role: shown in email fields, whole strip when alone, tap-only insert that locks lookups.

## 4. Settings

- [x] 4.1 Extensions page (switches, add from zip) and an extension's page (settings, remembered answers, model note, remove).

## 5. Ship

- [ ] 5.1 Built-in Reverse-domain email; `docs/extensions.md`; tests; 1.10.86 on the Fold8 (built and tested; Fold8 feel check pending).
