# Design

## Context

`DockView.onDraw` picks one of three surfaces: the collapsed pill and the floating pill both go through `drawPillSurface` (a layered Material shadow plus a hairline outline), and everything else gets the rectangular docked fill, `drawRect(0, floatRoom(), width, height)` in `palette.disc`, with the pull handle drawn inside it when `handleHeight > 0`. `floatRoom()` is the see-through room above the surface (a first-run tip, the floating hint, an open menu's outside-tap area), so the fill's top is the surface's real edge. The docked window is measured exactly to its content (`floatRoom + handle + bar + inset`); there are no pixels above it to draw a shadow into, and Android does not composite an IME window's drawing outside its bounds.

## Goals / Non-Goals

**Goals:**
- One fade, inside the docked surface's top edge, in the voice-bar state and (follow-up voicebar-rha) the open tap keyboard.
- No allocation per frame and no change to geometry, insets or touch.

**Non-Goals:**
- Reusing `drawPillSurface`'s outside shadow for the docked bar (it would be clipped at the window top).
- Making the cursor pad share the fade.

## Decisions

- **Inside, not outside, the edge.** The fade is a vertical gradient from the surface top (`floatRoom()`, the same value the fill uses) down 1.5 dp, drawn over the fill. Alternative: grow the window by a shadow strip above the bar. Rejected: it changes the measured height and the space the app gives up, which is out of scope.
- **When it applies.** The state where the docked pull handle shows (not collapsed, not floating, no drawer open and no drawer room held), plus, after Ryder asked for it on the tap keyboard, whenever the ABC keyboard is open (its edge-to-edge surface is the same docked fill, also when opened from the floating pill, where `inPill` is false) and while the keyboard's drawer room is held as it closes back into the docked bar. The fade sits at the surface's top (`floatRoom()`), the window's app/keyboard boundary; the keyboard panel starts 4 dp lower, so it doesn't cover the fade, and the panel's pull-down offset doesn't move the surface top. The cursor pad stays excluded. One private helper returns the fade's top (or null) and both `onDraw` and a `@VisibleForTesting` accessor use it, so the test and the draw path can't disagree. Menus and tips keep it because the surface's edge doesn't move under them.
- **Color.** Black, with its top-row alpha keyed to `palette.dark`: about 8% in light, 18% in dark (dark surfaces need more to register at all). `palette.dark` already follows the theme and the app-matched seed's lightness, so app matching needs no separate rule. Alternative: blend toward `palette.outline`. Rejected: outline reads as a line, not a fade, and differs per seed.
- **No per-frame allocation.** A `LinearGradient` from y=0 to the fade height in local coordinates, cached with its height and alpha; it's rebuilt only when either changes (density or light/dark). The draw translates the canvas to the surface top instead of rebuilding the shader for each edge position.

## Risks / Trade-offs

- [The fade is only ~4–5 px at xxhdpi and may be invisible on some panels] → That's the intent ("ever-so-tiniest"); strength lives in two constants if Ryder wants more after seeing it on the phone.
- [The ABC keyboard's top now carries the fade, so the expanded mode is no longer pixel-identical to before] → Intended by the voicebar-rha follow-up; it stays at the window's top edge rather than tracking the animating panel.
- [Robolectric's native canvas may antialias the gradient differently from a device] → Tests check bounds (darker on the top row, exact surface color past 1.5 dp, at most 10%/20% darker), not exact gradient values; a device visual check is still needed.
