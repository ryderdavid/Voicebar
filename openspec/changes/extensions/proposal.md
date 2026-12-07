# Proposal

## Why

Ryder gives every account its own address: the company's domain reversed, at his own domain (a Yahoo account is `com.yahoo@ryderdavid.com`). A catch-all delivers them all, so a leaked or abused address points at one company and can be cut off. Creating an account means looking up the company's domain first. The keyboard already knows which app it is typing into, so it can offer the address.

VoiceBar has no way to add a feature like this without changing the app itself. A small, declarative extension format lets features like this be switched on and off, and new ones be added from a zip file.

## What Changes

- An **Extensions** page at the top level of Settings: every extension with an on/off switch, its own settings, and *Add extension (.zip)*.
- A declarative extension format: a zip with `plugin.json` (and an optional `README.md`). An extension offers suggestions in the strip for kinds of fields, built from a small template language, with per-app lookups that may ask a fast cloud model once and remember the answer.
- The first extension, built in: **Reverse-domain email**. In email and username fields it offers `<company domain reversed>@<your domain>`.

## Capabilities

### New Capabilities

- `extensions` covers loading, validating, enabling and configuring extensions, the template and lookup rules, and how their suggestions appear and go in.

## Impact

New package `extensions` (manifest, templates, lookups, store, install). Strip choices gain an `EXTENSION` role in `VoicebarService` and `PopKeys`. Settings gain two pages. The manifest gains a package-visibility query for browsers.

Out of scope: extension code (no scripts or classes are loaded from a zip), browsers' site domains (`voicebar-g5t`), backup of extension data.
