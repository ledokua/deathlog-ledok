package net.ledok.deathshelperld.client.debug;

import net.ledok.deathshelperld.DeathsHelperLd;
import net.ledok.deathshelperld.client.ClientDeathLogStorage;
import net.ledok.deathshelperld.client.DeathsHelperLdClient;
import net.ledok.deathshelperld.client.RemoteDeathLogStorage;
import net.ledok.deathshelperld.client.gui.DeathsHelperConfigScreen;
import net.ledok.deathshelperld.client.gui.DeathLogScreen;
import net.ledok.deathshelperld.death_info.DeathInfo;
import net.ledok.deathshelperld.death_info.properties.MissingDeathInfoProperty;
import net.ledok.deathshelperld.death_info.properties.StringProperty;
import net.ledok.deathshelperld.platform.Platform;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * Dev-only end-to-end check, enabled with {@code -Ddeathshelper_ld.smoke=true} ({@code -Psmoke[=<world>]} /
 * {@code -PsmokeServer[=<address>]} on the dev runs). In a singleplayer world: gives the player a few items,
 * kills them, checks the death was logged, opens the death log screen and the settings page (screenshots in
 * {@code screenshots/deathshelper-smoke-*.png}), restores the death and checks the items came back. On a dedicated
 * server (the player must be made operator there): dies, then drives {@code /deaths view} — summaries,
 * fetching the complete entry, restore and delete over the network. Quits when done; results go to the log
 * as {@code [smoke] PASS/FAIL ...}.
 */
public final class SmokeHarness {

    public static final boolean ENABLED = Boolean.getBoolean("deathshelper_ld.smoke");

    private static int tick = 0;
    private static int step = 0;
    private static int deathsBefore;
    private static boolean failed = false;

    private SmokeHarness() {}

    public static void tick(Minecraft client) {
        var storage = DeathsHelperLdClient.getClientStorage();
        var server = client.getSingleplayerServer();
        if (client.player == null || client.level == null || storage == null) return;
        if (server == null) {
            tickRemote(client);
            return;
        }
        tick++;

        switch (step) {
            case 0 -> {
                if (tick < 60) return;
                deathsBefore = storage.getDeathInfoList().size();
                long unknown = storage.getDeathInfoList().stream()
                        .filter(info -> info.properties().values().stream().anyMatch(property -> property instanceof MissingDeathInfoProperty))
                        .count();
                DeathsHelperLd.LOGGER.info("[smoke] loaded {} existing entries ({} with properties of absent mods)", deathsBefore, unknown);
                check("existing log readable", !storage.isErrored());
                var playerId = client.player.getUUID();
                server.execute(() -> {
                    var player = server.getPlayerList().getPlayer(playerId);
                    if (player == null) return;
                    server.getPlayerList().op(player.getGameProfile());
                    player.getInventory().clearContent();
                    player.getInventory().setItem(0, new ItemStack(Items.DIAMOND_SWORD));
                    player.getInventory().setItem(9, new ItemStack(Items.GOLDEN_APPLE, 5));
                    player.getInventory().armor.set(3, new ItemStack(Items.IRON_HELMET));
                    player.getInventory().offhand.set(0, new ItemStack(Items.SHIELD));
                    player.setExperienceLevels(7);
                });
                next();
            }
            case 1 -> {
                // the client records what it sees: let the inventory sync reach it before dying
                if (tick < 20) return;
                var playerId = client.player.getUUID();
                server.execute(() -> {
                    var player = server.getPlayerList().getPlayer(playerId);
                    if (player != null) player.hurt(player.damageSources().generic(), Float.MAX_VALUE);
                });
                next();
            }
            case 2 -> {
                if (storage.getDeathInfoList().size() > deathsBefore) {
                    var info = storage.getDeathInfoList().getLast();
                    check("death recorded", true);
                    check("death message recorded", !info.getTitle().getString().isBlank());
                    check("inventory recorded", info.getPlayerItems().get(0).is(Items.DIAMOND_SWORD)
                            && info.getPlayerItems().get(36).is(Items.SHIELD)
                            && info.getPlayerArmor().get(3).is(Items.IRON_HELMET));
                    client.player.respawn();
                    next();
                } else if (tick > 200) {
                    check("death recorded", false);
                    finish(client);
                }
            }
            case 3 -> {
                if (tick < 40) return;
                DeathsHelperLdClient.openOwnLog();
                next();
            }
            case 4 -> {
                if (tick < 10) return;
                if (client.screen instanceof DeathLogScreen screen) {
                    check("screen opened", true);
                    screen.select(storage.getDeathInfoList().size() - 1);
                } else {
                    check("screen opened", false);
                }
                next();
            }
            case 5 -> {
                if (tick < 30) return;
                screenshot(client, "deathshelper-smoke-screen.png");
                next();
            }
            case 6 -> {
                if (tick < 10) return;
                client.setScreen(DeathsHelperConfigScreen.create(client.screen));
                next();
            }
            case 7 -> {
                if (tick < 30) return;
                screenshot(client, "deathshelper-smoke-config.png");
                next();
            }
            case 8 -> {
                if (tick < 10) return;
                DeathsHelperLdClient.openOwnLog();
                next();
            }
            case 9 -> {
                if (tick < 20) return;
                if (tick == 20) {
                    // the dialog at its longest must still fit: restored before, and incomplete
                    var info = storage.getDeathInfoList().getLast();
                    info.markRestored("Moderator", "2026-12-25 15:00:00");
                    info.setProperty(DeathInfo.INCOMPLETE_KEY, new StringProperty("deathshelper_ld.property.incomplete", "120x Diamond Block, 200x Cobblestone"));
                    ((DeathLogScreen) client.screen).confirmRestore(storage.getDeathInfoList().size() - 1);
                }
                if (tick < 40) return;
                screenshot(client, "deathshelper-smoke-restore.png");
                next();
            }
            case 10 -> {
                if (tick < 10) return;
                client.setScreen(null);
                check("restore allowed for an operator", ClientDeathLogStorage.canRestore());
                storage.restore(storage.getDeathInfoList().size() - 1, false);
                next();
            }
            case 11 -> {
                if (tick < 20) return;
                var playerId = client.player.getUUID();
                var player = server.getPlayerList().getPlayer(playerId);
                check("restore brought the items back", player != null
                        && player.getInventory().getItem(0).is(Items.DIAMOND_SWORD)
                        && player.getInventory().getItem(9).getCount() == 5
                        && player.getInventory().offhand.get(0).is(Items.SHIELD)
                        && player.getInventory().armor.get(3).is(Items.IRON_HELMET)
                        && player.experienceLevel == 7);
                // the logged stacks must stay independent of the restored ones
                var logged = storage.getDeathInfoList().getLast();
                check("log unchanged by restore", logged.getPlayerItems().get(9).getCount() == 5);
                check("entry survives a save/load round trip", roundTrips(logged, client));
                storage.restore(storage.getDeathInfoList().size() - 1, true);
                next();
            }
            case 12 -> {
                if (tick < 20) return;
                var player = server.getPlayerList().getPlayer(client.player.getUUID());
                check("adding gives the items on top", player != null
                        && player.getInventory().countItem(Items.DIAMOND_SWORD) == 2
                        && player.getInventory().countItem(Items.GOLDEN_APPLE) == 10
                        && player.getInventory().getItem(0).is(Items.DIAMOND_SWORD)
                        && player.experienceLevel > 7);
                finish(client);
            }
            default -> {}
        }
    }

    /**
     * On a dedicated server (quick-play multiplayer; the test script ops the player): dies, then drives an
     * operator's {@code /deaths view} — summaries, fetching the complete entry, restore and delete over the wire.
     */
    private static void tickRemote(Minecraft client) {
        tick++;
        var connection = client.player.connection;
        switch (step) {
            case 0 -> {
                if (tick < 100 || !client.player.hasPermissions(4)) {
                    if (tick > 1200) {
                        check("operator on the server", false);
                        finish(client);
                    }
                    return;
                }
                connection.sendCommand("clear @s");
                connection.sendCommand("give @s minecraft:diamond_sword");
                connection.sendCommand("give @s minecraft:golden_apple 5");
                next();
            }
            case 1 -> {
                if (tick < 20) return;
                connection.sendCommand("kill @s");
                next();
            }
            case 2 -> {
                if (tick < 40) return;
                client.player.respawn();
                next();
            }
            case 3 -> {
                if (tick < 40) return;
                connection.sendCommand("clear @s");
                connection.sendCommand("deaths view " + client.player.getGameProfile().getName());
                next();
            }
            case 4 -> {
                if (tick < 40) return;
                if (client.screen instanceof DeathLogScreen screen && screen.storage() instanceof RemoteDeathLogStorage remote) {
                    var infos = remote.getDeathInfoList();
                    check("remote log opened with summaries", !infos.isEmpty() && infos.getLast().isPartial());
                    screen.select(infos.size() - 1);
                } else {
                    check("remote log opened with summaries", false);
                    finish(client);
                    return;
                }
                next();
            }
            case 5 -> {
                if (tick < 40) return;
                var remote = (RemoteDeathLogStorage) ((DeathLogScreen) client.screen).storage();
                var info = remote.getDeathInfoList().getLast();
                check("complete entry fetched", !info.isPartial() && info.getPlayerItems().stream().anyMatch(stack -> stack.is(Items.DIAMOND_SWORD)));
                screenshot(client, "deathshelper-smoke-remote.png");
                remote.restore(remote.getDeathInfoList().size() - 1, false);
                next();
            }
            case 6 -> {
                if (tick < 40) return;
                var inventory = client.player.getInventory();
                check("remote restore brought the items back", inventory.contains(new ItemStack(Items.DIAMOND_SWORD)) && inventory.countItem(Items.GOLDEN_APPLE) == 5);
                var remote = (RemoteDeathLogStorage) ((DeathLogScreen) client.screen).storage();
                deathsBefore = remote.totalCount();
                remote.delete(remote.getDeathInfoList().getLast());
                next();
            }
            case 7 -> {
                if (tick < 20) return;
                client.setScreen(null);
                connection.sendCommand("deaths view " + client.player.getGameProfile().getName());
                next();
            }
            case 8 -> {
                if (tick < 40) return;
                check("remote delete removed the entry", client.screen instanceof DeathLogScreen screen
                        && screen.storage() instanceof RemoteDeathLogStorage remote && remote.totalCount() == deathsBefore - 1);
                finish(client);
            }
            default -> {}
        }
    }

    private static boolean roundTrips(DeathInfo info, Minecraft client) {
        var registries = client.getConnection().registryAccess();
        var copy = DeathInfo.decode(info.encode(registries), registries);
        return copy.fingerprint() == info.fingerprint() && copy.getPlayerItems().get(0).is(Items.DIAMOND_SWORD);
    }

    private static void next() {
        step++;
        tick = 0;
    }

    private static void check(String what, boolean ok) {
        if (!ok) failed = true;
        DeathsHelperLd.LOGGER.info("[smoke] {} {}", ok ? "PASS" : "FAIL", what);
    }

    private static void screenshot(Minecraft client, String name) {
        client.getToasts().clear(); // advancement toasts would cover the top-right corner
        Screenshot.grab(Platform.INSTANCE.gameDir().toFile(), name, client.getMainRenderTarget(),
                message -> DeathsHelperLd.LOGGER.info("[smoke] {}", message.getString()));
    }

    private static void finish(Minecraft client) {
        DeathsHelperLd.LOGGER.info("[smoke] DONE {}", failed ? "with failures" : "all passed");
        step = 99;
        client.stop();
    }
}
