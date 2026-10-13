# Changelog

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
