# Proposal

## Why

On Voicebar's keyboard the line between space and the letters above it (z x c v b n m) is fixed, so tuning it only trades one mistake for another: too many letters typed instead of spaces, or too many spaces instead of letters ("ignoring" became "ig or g"). When a slip does happen, nothing puts it right: "thebtyped" stays until the typing check runs, which waits for a 2-second pause and then a slow model. Gboard and iOS avoid both problems by weighing space with the language (a space is likely after a finished word, unlikely mid-word) and by fixing space slips after the fact.

## What Changes

- Space takes part in the unseen key resizing: near the border between space and the bottom-row letters, a touch goes to space or the letter by where it landed and by how likely the word is to end there. The middle of space stays space and the middle of each letter stays that letter.
- Run-together words are split on space: an unknown word that is two listed words with one of b, n, v, c, m between them (the keys above space) becomes those two words ("thebtyped" → "the typed"); two listed words run together with no letter between them are split too, with a stricter bar ("thetyped" → "the typed"). It shows in the strip's center like any correction and ⌫ straight after puts back what was typed.
- A word broken by a stray space is joined on the next space: two pieces typed with a tapped space between them, at least one of them not a word, that make a listed word together (or with one of b, n, v, c, m where the space went) become that word ("ig noring" → "ignoring"). ⌫ undoes.
- The typing check starts as soon as a just-finished word is not a word (not in the dictionary or the user's own words), instead of waiting for a 2-second pause.
- The typing check's model is chosen by measurement: Claude Opus 5.5 at low effort and Claude Haiku 5.5 are compared with today's Opus 5.5 at high effort on typed sentences with known mistakes, for time and catches; the fastest that keeps the catches is used.

Out of scope: personalized touch-offset learning, more than one space slip in a word ("ig or g" stays as typed), splitting into three or more words, and changes to dictation cleanup.

## Capabilities

### New Capabilities
- `space-key`: how a touch near space is decided, and how slips between space and the letters above it are fixed on space.
- `typing-check`: when the typing check starts and which model it uses.

### Modified Capabilities

## Impact

- `PopKeys.kt` (tap decision), `KeyboardSurface.kt` / `DockView.kt` (a word-end odds value passed to the keys), `VoicebarService.kt` (correction preview, space handling, typing-check scheduling), `voice/WordSuggester.kt` and `voice/PrefixIndex.kt` (word-end odds, split and join candidates), `voice/CloudTypingSentenceModel.kt` (model and effort).
- These files carry uncommitted work from the voicebar-ehp typing effort; this change builds on it.
- The model comparison makes a small number of paid API calls with the user's key.
