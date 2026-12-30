## Why
A cleanup model, Gemini 3.5 Flash-Lite in particular, sometimes answers a dictation of a few words with an empty `<text></text>`. Voicebar takes that as a failed cleanup: it asks again, warns, and loads Gemma, about 8 seconds for three words (voicebar-fjho).

## What Changes
- An explicitly empty reply to a short dictation (8 words at most) types the words as said, at once: no second request, no warning, no Gemma.
- An empty reply to a longer dictation is still a failure.

## Impact
Cleaner.kt, OpenAICleaner.kt, TranslatedCleaner.kt, LocalCleaner.kt and their tests.
