# Password manager suggestions in the strip

## Why

After the reverse-domain email extension, the next step on a sign-up form is usually 1Password. Ryder wants its suggestions in VoiceBar's tap strip, as Gboard shows them. Bead: voicebar-c1w.

## What Changes

- A built-in, code-backed extension, Password manager (`inline-autofill`), off by default, with the usual switch on the Extensions page.
- When it's on (Android 11+), VoiceBar declares inline-suggestion support and asks the autofill service for up to six chips per box, styled for the keyboard's light or dark look.
- The service's chips lie over the tap keyboard's strip while the keyboard is up on a page with a strip, replacing whatever the strip would show; they scroll sideways when they don't fit. Pinned chips (the service's own button) go last.
- A tap on a chip is the autofill service's: it fills the box (asking for a fingerprint if it wants). VoiceBar never sees the chips' contents.
- Manifests gain `"native"`, allowed only for VoiceBar's own built-ins.
