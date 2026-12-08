# Settings cleanup

## Why

The settings review (docs/settings-review.md) found two overloaded pages (Bar and Gboard: seven screens; Voice typing: six), a dozen settings nobody changes, five-to-seven-line summaries, mixed control styles, and dead code. Ryder asked for all of it to be fixed. Bead: voicebar-cjht.

## What Changes

1. Dead code and capitals: the unused model dialog, the leftover key dialogs on Voice and Cleanup, stale comments, the never-set "tiered" bar colours, 17 unused strings; sentence case for Cost tracking and Instant listen.
2. Footnotes belong to their group; summaries cut to one or two lines.
3. Settings that become automatic: keyboard heights (the handle sets them), the two interlocked typing-correction switches become one choice, read the words around, Parakeet when the connection is slow, use what's on screen, the child and voiceprint strength sliders, learn from corrections, dictionary words sent to speech recognition, find the send button, show tips. Voice experiments move to their own page.
4. Structure: Bar, Typing (with millennial mode), Gboard, Voice typing (with sending and AssemblyAI), Cleanup, Apps, API keys, Dictionary, Extensions, Help and about (logs, notices, crash report), Your data (export, import, cost tracking). Apps only on Home; one Try button.
5. Controls: connected button groups for short choices, millennial mode as one choice, drag to reorder the shortcut row, Gboard status as one card, skippable optional setup steps, an expandable list of spoken commands.
6. Material 3 Expressive theme and motion.
