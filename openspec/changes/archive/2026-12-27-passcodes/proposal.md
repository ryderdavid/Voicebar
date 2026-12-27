# Passcodes from notifications

## Why

One-time codes arrive by text and by email, so signing in means leaving the page, finding the code and carrying it back. Ryder wants the keyboard to catch the code from its notification and offer it where he's typing. Bead: voicebar-f11u.

## What Changes

- A built-in, code-backed extension, Passcodes (`passcodes`), off by default.
- With it on and notification access given, VoiceBar reads each new notification on the phone, picks out a one-time code if there is one, and keeps it in memory for five minutes.
- The code shows in the tap keyboard's strip, on the letters and on the number pad, named for the app it came from. A tap types it.
- Its page has rows for notification access and for Android's own hiding of codes, each saying whether it's done.

## Out of scope

- Reading texts or mail directly. Filling without a tap. The voice bar when the keys are closed.
