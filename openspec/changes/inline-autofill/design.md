# Design

- `method.xml`: `android:supportsInlineSuggestions="true"`.
- `VoicebarService.onCreateInlineSuggestionsRequest` returns `InlineAutofill.request` (one `InlinePresentationSpec`, 40–320 dp wide, 36 dp high, an `androidx.autofill` `InlineSuggestionUi` style with rounded chip backgrounds and keyboard ink) when the extension is on and SDK ≥ 30; otherwise null, so Android keeps its own menu.
- `onInlineSuggestionsResponse` inflates each suggestion at wrap-content size on the main executor, orders pinned last, and hands the views to `InlineStrip`; an empty response clears it. A generation counter drops late inflations from an earlier box; `onStartInput` (not restarting) clears the chips.
- The input view becomes a `FrameLayout` holding `DockView` and `InlineStrip` (a `HorizontalScrollView`). `DockView.inlineRect()` is the strip's bounds (from `PopKeys.stripBounds`, offset by `barTop`) while the keys drawer is open, not morphing or pulled, with no question in the strip and on the letters, numbers or symbols page; `placeInline()` (each draw, cheap when there are no chips) sets `PopKeys.stripHidden` and posts `InlineStrip.place`, which only re-lays out when the rectangle moves.
- `Manifest.native` / `Manifest.NATIVE`; `parse(json, builtIn)` refuses `native` from zips and lets a native built-in have no suggestions.
