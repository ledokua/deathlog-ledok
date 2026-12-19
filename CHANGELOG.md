# Changelog

## 1.0.5

Fixes for the Low findings of the 2026-12-19 audit.

- `/deaths list` shows each entry's id, and its clickable `[restore]` and new `[delete]` suggestions include it:
  `/deaths restore|delete <player> <index> <id>` refuses if that index now means another death (someone deleted an
  entry meanwhile). Without an id the commands work as before.
- `/deaths list` prints 5 entries per page, newest first, with `[older]`/`[newer]` links
  (`/deaths list <player> page <n> [search]`).
- Requests from the death log screen are limited to a burst of 10, then 4 a second, per player. Refused and
  unauthorized requests are logged at most once a minute per player. Requests for players with no deaths on record
  are answered without loading anything.
- Offline-player suggestions no longer list the log folder on every key press.
- A stack that cannot be saved (a count over 99 from a storage mod, a component that rejects its own value) is
  named on the entry ("Not saved"); the restore dialog and the restore commands warn that the restore is
  incomplete. The file keeps the item id and count in its slot instead of an empty slot.
- Clients append a new death to their log on the IO thread instead of re-encoding the whole log.

## 1.0.4

- Servers read a player's log on the IO thread when it is first needed, instead of stalling the server thread
  (and waiting for every other player's pending writes). Only the 32 most recently used logs stay in memory.
- Before a restore, the player's current inventory is logged as a snapshot entry, so a mistaken restore can be
  undone by restoring the snapshot. `/deaths restore <player> latest` skips snapshots.
- Restores and deletes from the screen are announced to operators and the server log, like the commands.
- Deleted entries are kept in `<world>/deathshelper_ld/deleted/<uuid>.dat` (with who deleted them and when).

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
