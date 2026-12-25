# DeathsHelper_LD

Keeps a log of every death — in every world and on every server. Each entry records the position,
dimension, death message, score and the **entire inventory** (plus Trinkets on Fabric / Curios on NeoForge),
and you can browse, search, copy and restore them in game.

> Minecraft 1.21.1 · Java 21 · Fabric (needs [Fabric API](https://modrinth.com/mod/fabric-api)) or NeoForge.
> Works on either side alone: on a client it logs your own deaths everywhere; on a dedicated server it logs
> every player's deaths and lets operators restore them. VectorLib (the UI library) is bundled in both jars.

![death log screen](docs/screen.png)

## Contents

[Getting started](#getting-started) · [The death log](#the-death-log) · [Server-side logging](#server-side-logging) ·
[Commands & permissions](#commands--permissions) · [Settings](#settings) · [File locations](#file-locations) ·
[Compatibility](#compatibility) · [Development](#development) · [License](#license--credits)

## Getting started

1. Install DeathsHelper_LD for your loader (plus Fabric API on Fabric).
2. Die. (Optional, but it makes the log more interesting.)
3. Press **End** (rebindable: *Controls → Miscellaneous → Open death log*), or use the **Deaths** button on the
   Statistics screen.

## The death log

- The list on the left holds every death in the current world or server, newest first (configurable). The
  search field (**Ctrl+F**) filters by anything recorded — death message, time, coordinates, dimension, item
  names; **Enter** selects the first match, **↑/↓** move through the list.
- Select an entry to see its details and the inventory as it was when you died, accessory slots included.
  Hover an item for its tooltip; **middle-click** it to spawn it (creative) or copy a `/give` command for it.
- **Right-click** an entry for *Restore*, *Copy coordinates*, *Copy teleport command* and *Delete* (the
  detail view has Restore/Delete buttons too; **Delete** on the keyboard asks to delete the selected one).
- **Restore** puts the recorded inventory, XP and accessory slots back. *Replace* overwrites what you carry now;
  *Add* leaves that in place and gives the items and XP on top (what has no free slot goes to a free place or drops). In
  singleplayer it needs cheats enabled; on servers it is an operator action (see below). A dead player has to
  respawn first. It asks for confirmation first, because the same items usually went into the grave as well.

## Server-side logging

On a dedicated server every player's deaths are recorded. Operators with the mod on their client get the
same screen for any player through `/deaths view <player>` — including restoring (while the player is
online) and deleting entries. Without the client mod, `/deaths list` prints the log to chat with clickable
restore and delete suggestions, 5 entries per page. Players without the mod can join as usual. Deaths that another mod cancels (revive
mods) are not logged.

**Old deaths are deleted for good:** a server keeps death records for 2 days, then removes them, including those in
`deleted/`, at its start and about once an hour while the log is used. `delete_deaths_after_days` in
`config/deathshelper_ld-server.json` sets the number of days (whole numbers, `0` keeps everything; read at the server
start). If that file can't be read, nothing is deleted. Client logs are never cleaned up.

> **Updating a server from 1.0.6 or older:** the first start deletes every record older than that. Copy
> `<world>/deathshelper_ld/` first, or put the config file with the number you want in place before that start.

A restored entry is marked (*Restored: time by whom*) and is not restored a second time unless the command adds
`force`; the screen never forces. With Graves_LD installed the restore also settles the death's grave first (see
Compatibility).

## Commands & permissions

| Command | Permission node | |
|---|---|---|
| `/deaths list <player> [page <n>] [search]` | `deathshelper_ld.list` | Print the player's deaths, newest first, 5 per page (indices are stable even when filtered) |
| `/deaths view <player>` | `deathshelper_ld.view` | Open the player's log in the death log screen (needs the mod on your client) |
| `/deaths restore <player> <index> [<id>]\|latest [add] [force]` | `deathshelper_ld.restore` | Restore a death (player must be online and alive); `add` keeps what the player carries and gives the items on top; `force` restores an entry that was already restored or whose grave was claimed |
| `/deaths delete <player> <index> [<id>]` | `deathshelper_ld.delete` | Delete a death |

The id is the one `/deaths list` shows next to each entry (its suggestions fill it in): with it, a command refuses
if the index now means another death because the log changed meanwhile.

Without a permission mod every node needs operator level 4. On Fabric the nodes go through
[fabric-permissions-api](https://github.com/lucko/fabric-permissions-api) (LuckPerms & co.); on NeoForge
through NeoForge's PermissionAPI. Server commands only exist on dedicated servers.

## Settings

*Mod Menu → DeathsHelper_LD* on Fabric, *Mods → DeathsHelper_LD → Config* on NeoForge, or the gear in the
death log screen.

| Option | Default | |
|---|---|---|
| Screenshot on death | off | Takes a screenshot whenever you die |
| Death coordinates in chat | off | Posts where you died to your chat (only you see it), click to copy |
| Newest deaths first | on | List order in the death log screen |

Stored in `config/deathshelper_ld.json`. A dedicated server has its own file, see
[Server-side logging](#server-side-logging).

## File locations

- Client logs: `<instance>/deathshelper_ld/deaths_<hash>.dat` — one per singleplayer world (by folder name),
  per server (by address) and per LAN world or Realm (by name).
- Server logs: `<world>/deathshelper_ld/<player uuid>.dat` — inside the world save, so they travel with backups.
  Deleted entries move to `<world>/deathshelper_ld/deleted/<player uuid>.dat`; a restore first logs the player's
  current inventory as a snapshot entry, so it can be undone.

Both are uncompressed NBT. Entries and items whose mod is gone (a Trinkets entry on a pack without Trinkets,
items of a removed mod) are kept untouched in the file and come back if the mod does.

**What is recorded:** the 36 main slots, the 4 armor slots, the offhand, and Trinkets (Fabric) or Curios (NeoForge)
slots. Stacks that a mod keeps in the player inventory itself, beyond those places (Prisms_LD's backpack), are recorded
and restored too; if a restore finds no place for one, it drops at the player, for them alone and without despawning.
The item held on the cursor is recorded too. Graves_LD 1.0.7+ puts it into the grave; without that it falls to the
ground when the player respawns, and a restore makes a second one if somebody picked it up. Not recorded: other mods' separate player slots (the Accessories mod, backpack slots and the like). A stack that cannot be saved (for example a count over 99 from a storage mod) is named on the entry as
*Not saved*, and a restore of that entry warns that it is incomplete.

## Compatibility

- **Trinkets** (Fabric) and **Curios** (NeoForge): accessory slots are recorded, shown and restored.
- **Graves_LD** 1.0.4+ (Fabric, optional, found at runtime): before a server restore, an unclaimed grave of that
  death is emptied so the restore is the only copy, and a claimed grave refuses the restore unless `force` is given.
  Items that only the grave had go to the player as well; a grave that can't be read is not emptied, and the restore is
  refused.
  Items kept on death (soulbound slots) are overwritten by a restore, not doubled, unless the player has put them
  away since respawning. A restore with `add` leaves them out. That needs Graves_LD 1.0.7+; with an older one, or if the
  grave no longer knows them, it is refused unless `force` is given, and then hands out everything.
- **Inventory_LD** 0.2.0+ (optional, found at runtime): weapons go back into the weapon slots they were in.
- **Eden_LD** 1.3.170+ (Fabric, optional, found at runtime): opened logs (`/deaths view`), restores and deletions are written into its staff log.
- **Mod Menu** (Fabric): config button.
- **fabric-permissions-api** / NeoForge PermissionAPI: per-node permissions.
- Logs written by the Fabric and the NeoForge version are interchangeable.

## Development

Gradle MultiLoader layout: `common/` holds all logic (vanilla Mojmap + VectorLib only), `fabric/` and
`neoforge/` are thin loader glue.

```bash
./gradlew build                    # fabric/build/libs + neoforge/build/libs
./gradlew :fabric:runClient        # dev client (Fabric, run dir fabric/run)
./gradlew :neoforge:runClient      # dev client (NeoForge, run dir neoforge/run); -PquickPlay=<world>
./gradlew :fabric:runServer        # dedicated server (fabric/run-server)
```

Headless end-to-end checks (`[smoke] PASS/FAIL` lines in the log; see `client/debug/SmokeHarness.java`):

```bash
xvfb-run -a ./gradlew :fabric:runClient -Psmoke              # singleplayer, world fabric/run/saves/test
xvfb-run -a ./gradlew :neoforge:runClient -Psmoke            # the same on NeoForge
xvfb-run -a ./gradlew :fabric:runClient -PsmokeServer        # against a running dev server; op the player there
```

VectorLib resolves from the local Maven repository: run `./gradlew publishToMavenLocal` in the VectorLib
repo first (version in `gradle.properties`).

## License & credits

MIT. By LeDok, based on [DeathLog](https://github.com/gliscowo/deathlog) by glisco (MIT).
