# Changelog

## 1.0.3

Restores no longer hand out a second copy of a death's items (audit H1).

- A restore asks first: a confirmation dialog warns that the items also went into the grave and that the restore
  replaces what the player carries now.
- On servers a restored entry is marked ("Restored: <time> by <staff>", saved in the log) and a second restore of it
  is refused. `/deaths restore <player> <index>|latest force` overrides that; the GUI never forces.
- With **Graves_LD** 1.0.4+ (found at runtime, no hard dependency) a server restore first deals with the death's
  grave: an unclaimed grave is emptied, so the restore is the only copy; a claimed grave refuses the restore unless
  forced (the player already has the items); a destroyed or missing grave lets it through.
- New deaths also record the world's game time, which links them to the grave made in the same tick. Older entries
  are matched by position.

## 1.0.1

- Servers append a death to the player's log on the IO thread instead of reading, decoding and rewriting the whole
  log on the server thread at every death.
- A player's log is read on first use, after any deaths still being written to it.

## 1.0.0

First release, based on glisco's DeathLog (MIT) and rebuilt around VectorLib.

- Fabric and NeoForge (Minecraft 1.21.1) from one code base; works on the client alone, the server alone, or both.
- Every death records position, dimension, death message, time, score/XP and the whole inventory, plus
  Trinkets (Fabric) / Curios (NeoForge) slots. Entries and items of mods that are later removed stay in the
  file untouched.
- Death log screen: search, newest-first list, inventory view with item tooltips, middle-click to spawn or copy
  `/give`, right-click menu (restore, copy coordinates, copy teleport command, delete with confirmation),
  keyboard navigation; pauses singleplayer.
- Restore in singleplayer (with cheats) and for operators on servers — refused while the player is dead.
- Dedicated servers: `/deaths list|view|restore|delete` with permission nodes (fabric-permissions-api, NeoForge
  PermissionAPI); operators with the client mod browse any player's log in the screen. Deaths that a mod
  cancels are not logged. Logs live in the world save.
- Optional screenshot on death and death coordinates in chat; Mod Menu / NeoForge mods-list config screen.
- English and Ukrainian (partial Brazilian Portuguese).
- Atomic saves on one IO thread; server requests are checked against the entry the operator saw.
