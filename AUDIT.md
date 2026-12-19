# DeathsHelper_LD audit (1.0.1)

Audited 2026-12-19, read-only. Scope: the working tree at `mod_version=1.0.1`. HEAD (`5d136e9`) is still 1.0.0, and the
1.0.1 append-on-death change is **uncommitted** (see L6).

**Mod at a glance:** Minecraft 1.21.1, MultiLoader (`common` + Fabric via Loom + NeoForge via ModDevGradle), Mojang
mappings, VectorLib (GUI). Optional dependencies: Trinkets (Fabric), Curios (NeoForge), fabric-permissions-api /
NeoForge PermissionAPI. How it works:
- A `ServerPlayer#die` mixin captures a death (inventory, armor, offhand, XP/score, position, message, Trinkets/Curios)
  into `<world>/deathshelper_ld/<uuid>.dat` (uncompressed NBT). This runs on dedicated servers only.
- Every client also keeps its own log per world/server under `<game dir>/deathshelper_ld/`.
- Staff use `/deaths list|view|restore|delete` and the GUI. GUI actions are C2S payloads checked by index + fingerprint.

## Critical

None found.

## High

### H1. Restore is an unlimited full copy, so it duplicates items alongside Graves_LD
**Status: fixed in 1.0.3** (with Graves_LD 1.0.4). A restored entry is marked and a repeat is refused unless forced. The
GUI asks for confirmation. Graves_LD's `GraveRestoreApi` is called first: an unclaimed grave is emptied, a claimed one
refuses the restore unless forced. Open: kept (soulbound) slots need Graves_LD to report them before a restore can skip
them (the dialog warns staff); XP restore is still not optional.

- `common/.../server/DeathsHelperLdServer.java:210-226` (command), `:322-339` (GUI payload), `:240-243`;
  `death_info/properties/InventoryProperty.java:79-89`; `death_info/properties/ScoreProperty.java:55-61`;
  `fabric/.../compat/TrinketComponentProperty.java:79-84`; `client/gui/DeathLogScreen.java:364-370`
- **Problem:** a restore writes a fresh NBT copy of the logged inventory, armor, offhand, Trinkets and XP onto the
  target. Nothing records that an entry was restored, nothing stops the same entry being restored again, and nothing
  checks whether the items still exist elsewhere.
  - The capture runs at the first `getGameRules()` call in `die()`. That is before Graves_LD's
    `LivingEntity#dropAllDeathLoot` HEAD hook (`Youre-in-grave-danger/.../mixin/LivingEntityMixin.java:16`). So the
    grave and the log hold the same items, and the XP that Graves_LD/vanilla drop is in the log too.
  - The GUI Restore button sends the request on one click with no confirmation. Delete does have a confirmation dialog.
  - `/deaths restore <p> latest` can be re-run freely.
- **Impact:** every restore while the grave is unclaimed, or after the player already looted it, creates a full second
  set of gear and XP. On FallenEden this includes RPG gear with components and Trinkets. Duplicating it again only needs
  another click or command, and a misclick or a compromised `restore` holder is enough.
- **Fix:**
  - Store a `restored_by`/`restored_at` marker on the entry. Refuse a second restore unless forced
    (`/deaths restore ... force`).
  - Before restoring, show the staff member a confirmation with the grave state. Graves_LD has the death time and
    position, so the mod can at least warn "grave still exists / was claimed".
  - Better: restore only when the matching grave is gone, or let the restore delete or claim the grave.
  - Make XP restore optional.

## Medium

### M1. Restore silently destroys the target's current inventory, XP and trinkets
**Status: fixed in 1.0.4.** Before every server restore (command and GUI), the target's current inventory, armor,
offhand, XP and Trinkets/Curios are logged as a snapshot entry ("Inventory before restoring death #i (by X)"). Staff
are told its index, and restoring it undoes the restore. `latest` skips snapshots. Open (needs LeDok): a merge mode that
hands the items over instead of replacing; the singleplayer restore takes no snapshot.

- `InventoryProperty.java:79-89` (`inventory.clearContent()`), `ScoreProperty.java:55-61` (sets XP absolutely),
  `TrinketComponentProperty.java:79-84` (`readFromNbt` overwrites the slots)
- **Problem:** restoring replaces the target's inventory. Everything the player gathered since respawning is deleted,
  with no snapshot or warning. Curios moves orphaned stacks into the inventory, but Trinkets and the main inventory have
  no such handling.
- **Impact:** irreversible item and XP loss when staff restore a player who has been playing since the death. This is
  the most likely staff mistake.
- **Fix:** before overwriting, log the target's current state as a new entry (reuse `capture` with a "pre-restore"
  message). Better still, offer a merge mode that hands the items over and drops the overflow at the player.

### M2. Unbounded data growth, plus O(n) work per death and per first view
**Status: partly fixed in 1.0.4; the rest needs LeDok.**
- Fixed: logs are read and decoded on the IO thread, never on the server thread. Commands and GUI requests continue
  when the log is loaded. The load runs after any queued writes, so the global 10 s `flush()` is gone, which also
  closes L1. Deaths recorded during a load are merged in.
- Fixed: at most 32 decoded logs stay in memory (least recently used dropped, re-read on demand).
- Needs LeDok: a retention limit (cap per player and/or maximum age), because it deletes evidence, and compressed
  files, because older versions could no longer read them after a downgrade. Until then files still grow, and each
  append still rewrites the player's file (on the IO thread).

- `server/ServerDeathLogStorage.java:49-59, 93-103`; `storage/BaseDeathLogStorage.java:117-148, 174-180`
- **Problem:**
  - There is no retention limit, age-out or per-player cap. Every death stores a full inventory, including shulker and
    backpack contents, as uncompressed NBT.
  - 1.0.1 moved appends to the IO thread, but each append still reads, re-parses and rewrites the player's whole file.
  - The first `getDeathInfoList` for a player (`/deaths view`, `/deaths list`, any GUI request, the Eden moderation
    "Deaths" button) runs on the server thread:
    - It calls `flush()`, which waits for the **global** IO queue (every player's pending appends) for up to 10 s.
    - It then decodes the entire file. The code comment itself measures 160 ms on live.
  - Decoded lists stay in `deathInfos` until the server stops and are never evicted. Each viewed profile pins all of its
    `ItemStack`s in heap.
- **Impact:**
  - Tick stalls when staff open a log, which get worse each season.
  - Heap growth on a server with a known heap budget (OOM 2026-11-14).
  - File size and IO grow quadratically for frequent dyers. For reference, a local client log
    (`~/.local/share/ua.com.minestar.launcher/packs/falleneden/deathshelper_ld/`) holds 48 deaths in 56 KB, light
    inventories only.
- **Fix:**
  - Add a configurable cap and/or maximum age, pruned on append. Compress the files (`NbtIo.writeCompressed`).
  - Load logs off-thread: hand the result back with `server.execute`. Only flush that profile's pending writes, not the
    whole queue.
  - Evict cached lists (LRU, or on log-out of the viewer).

### M3. GUI restore/delete leave no staff-visible audit trail, and deletes are permanent
**Status: fixed in 1.0.4, except the Eden_LD hook.** GUI restores, deletes and grave notes are now broadcast to ops
(and the server log) like the commands. Deleted entries (command and GUI) are appended to
`<world>/deathshelper_ld/deleted/<uuid>.dat`, marked with who deleted them and when, instead of being lost. Needs
LeDok: a hook into Eden_LD's staff audit (`eden_ld_staff_audit/`) needs a contract with Eden_LD.

- `DeathsHelperLdServer.java:336-338, 341-349` vs `:224, :235`
- **Problem:**
  - Command restore/delete broadcast to ops (`sendSuccess(..., true)`). The GUI paths only write an INFO line to the
    server log, and the deleted entry's content is not kept anywhere.
  - Neither path reports to Eden_LD's staff audit (`eden_ld_staff_audit/`).
- **Impact:** a holder of both `restore` and `delete` can restore an entry and then delete it. The evidence is gone
  apart from a log line that rotates away. A restore duplication (H1) is then hard to trace.
- **Fix:**
  - Broadcast GUI actions like the commands do.
  - Soft-delete: move deleted entries to a `deleted/` file, or mark them as deleted.
  - Emit a hook or event Eden_LD can record.

## Low

### L1. A flush timeout can lose a death record
**Status: fixed in 1.0.4 as a side effect of M2** (no flush before loading; deaths recorded during a load are merged).

- `ServerDeathLogStorage.java:49-59` with `BaseDeathLogStorage.java:174-180`
- **Problem:** if `flush()` times out (10 s IO backlog), the file is loaded before a queued append lands. The new death
  is missing from memory. The next `delete` then `save()`s the full in-memory list over the file, erasing that death.
- **Impact:** rare, under heavy IO, but silent.
- **Fix:** do not load or allow saves after a timed-out flush. Or track pending appends per profile and merge them into
  the loaded list.

### L2. No rate limiting on C2S requests
**Status: fixed in 1.0.5.** Per-player token bucket on all C2S requests (burst 10, then 4/s; extra requests are
dropped). Unauthorized and dropped requests are logged at most once a minute per player. Requests for a UUID with no
log file are answered "changed" without loading or caching anything (`ServerDeathLogStorage#hasLog`). Left as is:
`handleInfoRequest` still measures the exact NBT size before sending (`encodedSize`), because the 1 MiB payload
limit needs the exact size; the rate limit now bounds that cost.
- `DeathsHelperLdServer.java:296-320`
- **Problem:**
  - Any modded client can spam requests. Each unauthorized one writes a WARN line, which means log spam.
  - A `view` holder (on live, moderators per the 2026-11-28 Eden update) can make the server encode the NBT twice
    (`encode` + `encodedSize`) and send up to ~960 KB per request, without limit.
  - A holder can also request arbitrary UUIDs. Each one adds an empty list to `deathInfos` and triggers a flush.
- **Fix:** add a per-player cooldown, rate-limit the unauthorized WARN, and skip the cache for profiles that have no
  file.

### L3. Commands act by bare index with no fingerprint
**Status: fixed in 1.0.5.** `/deaths list` shows each entry's id (its fingerprint, 8 hex digits), and its
`[restore]` and new `[delete]` suggestions include it. `/deaths restore|delete <player> <index> <id>` refuses when
the entry at that index has another id. The id stays optional, so typed commands without it keep working on the
bare index (by choice, for compatibility; `latest` is unaffected).
- `DeathsHelperLdServer.java:120-128, 150-151, 210-237`
- **Problem:** the restore suggestion in `/deaths list` (SUGGEST_COMMAND) and `/deaths delete <i>` use plain indices.
  After a delete by someone else, or by the GUI, the same index points at a different death.
- **Impact:** the wrong death gets restored or deleted. Combined with H1/M1, the wrong items are copied or destroyed.
- **Fix:** put the fingerprint (or a stable entry id or timestamp) in the command and check it, as the payloads do.

### L4. Some items are missing from the log, so a restore is incomplete
**Status: partly fixed in 1.0.5.**
- Fixed: stacks that cannot be saved are found when the death is captured. The entry gets an "incomplete" line
  naming them, which shows in the GUI, in `/deaths list`, in the restore dialog and in the restore command's reply.
  In the file, the slot keeps the item id and count under a placeholder key instead of becoming an empty slot. The
  placeholder loads as unreadable, so it is kept and never restored as a stripped item.
- Fixed: the README documents the covered slot sets.
- Needs LeDok: capturing more inventories (Accessories, other mods' player slots, the cursor stack) is a scope
  decision. It depends on which of those mods the packs use, and each needs its own soft integration.
- `InventoryProperty.java:42-52, 120-125`
- **Problem:**
  - A stack that fails `saveOptional` becomes an empty slot, with only an ERROR in the log. Examples: count > 99 from
    storage mods, or a component that rejects its own value.
  - Only the 36 main slots, armor, offhand and Trinkets/Curios are captured. Extra inventories from other mods are not
    (Accessories, mod-specific player slots, items carried on the cursor).
- **Impact:** staff believe a restore is complete when it is not.
- **Fix:** flag entries that had unsaveable stacks, so the GUI shows "incomplete". Document the covered slot sets.

### L5. Server-thread work in small paths
**Status: fixed in 1.0.5.**
- The known-profile set is listed once at start and updated on every append.
- `/deaths list` pages 5 entries, newest first, with `[older]`/`[newer]` links.
- The client appends new deaths through `append()` on the IO thread. The client log is still unbounded; retention
  is the same open M2 question for LeDok.
- `DeathsHelperLdServer.java:251-262` / `ServerDeathLogStorage.java:62-75`
  - **Problem:** tab completion runs `Files.list` on the log folder on the server thread for every suggestion request.
  - **Fix:** cache the profile set and update it on append.
- `DeathsHelperLdServer.java:136-176`
  - **Problem:** `/deaths list` prints every entry (about 8 chat lines each) with no paging.
  - **Fix:** page the output.
- `client/ClientDeathLogStorage.java:86-91`
  - **Problem:** each client death re-encodes the whole local log on the render thread. This is the same O(n) pattern
    1.0.1 removed on the server. The client log is unbounded too.
  - **Fix:** reuse `append()` on the client.

### L6. The live release is not reproducible from git
**Status: fixed** by commit `09e28ad` (the live 1.0.1 state, with the wrapper). The wrapper jar's sha256 matches the
official Gradle 9.7.0 checksum. Not done: a `v1.0.1` git tag, which waits for LeDok's OK.
- Working tree vs HEAD.
- **Problem:**
  - The 1.0.1 change (`append`, the lazy-load `flush()`) and the version bump are uncommitted.
  - `gradle/wrapper/gradle-wrapper.jar` is modified as well (59,536 to 47,505 bytes), along with `gradlew` and the
    wrapper properties.
- **Impact:** the jar on live cannot be rebuilt from a commit. The changed wrapper binary has not been reviewed.
- **Fix:** check the wrapper jar against the official checksum for its Gradle version, then commit and tag 1.0.1.

## Checked and found sound
- Every C2S action is permission-checked server-side before any data is touched. Index bounds and fingerprint are
  checked against the server list.
- Payload handlers run on the main thread on both loaders. No client-sent NBT is ever decoded.
- Restore never hands out the logged `ItemStack` instances: it round-trips through NBT.
- Restore is refused for offline or dead targets.
- Restore needs `deathshelper_ld.restore` (default op 4). `canRestore` in the open-screen packet is cosmetic: the
  server re-checks it.
- The client "copy /give" and creative spawn go through vanilla validation (needs op / creative), so they are no
  privilege escalation.
- S2C payloads are size-bounded (768 KB summaries / 960 KB entry, under the 1 MiB limit).
- Writes are atomic (tmp + move) through one IO thread. Unreadable or incompatible files are never overwritten.
- Items and properties from removed mods are kept verbatim.
- A failure in the death hook is caught and cannot break `die()`.
- Client-only classes are isolated from the dedicated-server classpath on both loaders.

## Coverage and limits
- **Read in full:**
  - Every Java file in `common/`, `fabric/` and `neoforge/`: storage, `DeathInfo` and properties, server, network,
    platform, mixins, client storage, `GiveCommand`, config, the Trinkets/Curios compat.
  - The action/restore/delete paths of `DeathLogScreen`.
  - The mod metadata and the uncommitted 1.0.1 diff.
- **Skimmed only:** GUI layout and rendering code (`DeathLogScreen`, theme, config screen) and `SmokeHarness`. The
  smoke harness only runs with `-Ddeathshelper_ld.smoke=true`.
- **Graves_LD interplay:** checked only against its capture hook, not its full claim and XP logic.
- **Not checked:** the live LuckPerms grants (beyond the 2026-11-28 suggestion to give `deathshelper_ld.view` to
  moderators), live file sizes, and other mods that keep items on death (soulbound, arena rules), which make H1 worse.
- Nothing was built, run or tested.
