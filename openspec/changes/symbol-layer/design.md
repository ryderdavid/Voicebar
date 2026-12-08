# Design

- `PopKeys.backToLetters(typed)` now returns to `Page.LETTERS` only when `typed` is in `APOSTROPHES` (`'`, `’`) and the page is NUMBERS or SYMBOLS; it's called after tapped characters and held alternates as before.
- `PopKeys.commit` for `Kind.SPACE` types the space, then returns to LETTERS from NUMBERS or SYMBOLS.
- `pageSlid` (slide from a page key) no longer keeps the symbol page: a non-digit goes to LETTERS (unless it began on the number pad), a digit goes back to the page it began on.
- Sources: 9to5Google, "Gboard rolls out ‘auto-switch after apostrophes’" (2026-02-14); Apple Community threads on iOS returning to letters after space and apostrophe.
