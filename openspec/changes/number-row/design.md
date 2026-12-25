## Context

The keyboard's rows are laid out in the panel from under the suggestion strip to its bottom margin. The bottom row takes an even share of that room and the rows above share the rest, with a little extra room over the bottom row. The panel's height is the set keyboard height (the handle's grip and the settings sliders) plus the bar's row.

## Decisions

- **The panel grows by a band.** With the row on, the panel is taller by one letter row plus a row gap, worked out from the room the four rows had. The layout recovers that room from the taller panel by the inverse of the same formula, so the letter rows are exactly the size they are without the number row. The bottom row's height and vertical position come from that room on every page. The page key stays put, and Space is wider on the letters page.
- **The band applies on every page.** The setting changes the keyboard's height, not just the letters page, so switching to ?123 doesn't resize the window or jump the app. Pages without the row give the band to their upper rows. The number pad for number fields divides the taller panel evenly.
- **The set height stays the four-row height.** The sliders, "Default" and the grip's detent keep their meaning. The band is a quarter of the rows' room plus a constant, so the panel grows 1.25 times as fast as the set height; the grip divides the finger's travel by 1.25 to keep the edge under the finger.
- **Digit holds** come from one table and apply wherever a digit key is held except the number pad. The superscript is the default under the finger, as Gboard does.
- **The top letter row without digits.** Its keys keep their second symbols and accents. Where a key has no digit hint, that symbol moves into the hint's corner.
- **Row-index assumptions.** Code that took "the row above Space" as row 2, and swipe typing's letters as the first three rows, now counts from the bottom or filters letters, so the extra row doesn't move them.

## Risks / Trade-offs

- [A taller keyboard covers more of the app] → off by default; the band equals one letter row at the set height.
- [On short landscape screens the band adds to the height cap] → the band is added after the cap; if this is too tall on the Fold8's cover screen, cap the total instead.
- [Typing a digit with one-shot shift on clears the shift] → same as tapping a symbol today.
