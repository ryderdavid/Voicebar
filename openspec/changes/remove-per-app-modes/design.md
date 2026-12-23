## Context

`Prefs.LAST_MODE_KEYS` already remembers Voicebar's last mode for all apps; `DockView.setDrawer` writes it when the user opens or puts away the keyboard. Per-app modes were a layer over it.

## Decisions

- **Drop the layer, keep the memory.** The old "Usual" path becomes the only path, so its tested behavior carries over unchanged.
- **Old `app_mode.*` prefs are left in place, unread.** They are tiny, and an old backup can be restored without special handling. Deleting them would gain nothing the user can see.
- **The number pad stays an exception.** It follows the kind of box, not the app, and opens with `remember = false`.

## Risks

- With Instant Listen on "tap", messaging apps used to open the voice bar even after typing. They now open the keyboard if that was last used, and don't listen. This is the intended result.
