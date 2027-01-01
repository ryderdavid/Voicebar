## Why

A cleanup model can add a detail that was never said, and with swipe to send it goes out unread. The checks look for
words that were dropped or swapped for words on the screen; none looks for words that were added. The examples of hand
fixes in the cleanup prompt can also hold a "fix" that is mostly other text, which shows the model the wrong habit.

## What Changes

- A cleanup that adds words or numbers nobody said is not typed: the dictation goes in as heard, at once.
- A hand fix only becomes an example when most of it is still the dictation. Saved examples that aren't are removed.

## Capabilities

### New Capabilities

- `dictation-cleanup`: what a cleanup may not add, and which hand fixes it learns from.

### Modified Capabilities

None.

## Impact

`voice/CleanupAdditions.kt` (new), the four cleaners, `voice/CleanupExamples.kt`, and tests. No setting, no extra request.
