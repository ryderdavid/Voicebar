# Design

## Context

`DockView.onDraw` picks one of three surfaces: the collapsed pill and the floating pill both go through `drawPillSurface` (a layered Material shadow plus a hairline outline), and everything else gets the rectangular docked fill, `drawRect(0, floatRoom(), width, height)` in `palette.disc`, with the pull handle drawn inside it when `handleHeight > 0`. `floatRoom()` is the see-through room above the surface (a first-run tip, the floating hint, an open menu's outside-tap area), so the fill's top is the surface's real edge. The docked window is measured exactly to its content (`floatRoom + handle + bar + inset`); there are no pixels above it to draw a shadow into, and Android does not composite an IME window's drawing outside its bounds.

## Goals / Non-Goals

**Goals:**
- One fade, inside the docked surface's top edge, in the voice-bar state only.
- No allocation per frame and no change to geometry, insets or touch.

**Non-Goals:**
- Reusing `drawPillSurface`'s outside shadow for the docked bar (it would be clipped at the window top).
- Making the expanded keyboard or cursor pad share the fade: their surface top moves while the panel animates, and leaving them alone keeps the expanded mode pixel-identical.

## Decisions

- **Inside, not outside, the edge.** The fade is a vertical gradient from the surface top (`floatRoom()`, the same value the fill uses) down 1.5 dp, drawn over the fill. Alternative: grow the window by a shadow strip above the bar. Rejected: it changes the measured height and the space the app gives up, which is out of scope.
- **When it applies.** Exactly the state where the docked pull handle shows: not collapsed, not floating, no drawer open and no drawer room held. One private helper returns the fade's top (or null) and both `onDraw` and a `@VisibleForTesting` accessor use it, so the test and the draw path can't disagree. Menus and tips keep it because the surface's edge doesn't move under them.
- **Color.** Black, with its top-row alpha keyed to `palette.dark`: about 8% in light, 18% in dark (dark surfaces need more to register at all). `palette.dark` already follows the theme and the app-matched seed's lightness, so app matching needs no separate rule. Alternative: blend toward `palette.outline`. Rejected: outline reads as a line, not a fade, and differs per seed.
- **No per-frame allocation.** A `LinearGradient` from y=0 to the fade height in local coordinates, cached with its height and alpha; it's rebuilt only when either changes (density or light/dark). The draw translates the canvas to the surface top instead of rebuilding the shader for each edge position.

## Risks / Trade-offs

- [The fade is only ~4–5 px at xxhdpi and may be invisible on some panels] → That's the intent ("ever-so-tiniest"); strength lives in two constants if Ryder wants more after seeing it on the phone.
- [On closing the ABC keyboard the fade appears when the drawer room is released, not during the shrink] → It is under 2 dp and faint; the alternative of drawing it on the moving panel edge would touch the expanded mode.
- [Robolectric's native canvas may antialias the gradient differently from a device] → Tests check bounds (darker on the top row, exact surface color past 1.5 dp, at most 10%/20% darker), not exact gradient values; a device visual check is still needed.
