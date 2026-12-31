# Design

Pause markers are removed in `FishFrames.dictation`, the one place all Fish text passes and where speaker markers already go. Other engines are untouched.

- Only `[pause]`, with an optional short, medium or long, is removed in any letter case. Other bracketed text and the spoken word "pause" stay.
- Neighbouring markers become one space. Punctuation after a marker joins the word before it.
- A turn of only markers becomes empty text, as a turn of only speaker markers already does.
