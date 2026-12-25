package net.ledok.deathshelperld.fabric.gametest;

import net.fabricmc.fabric.api.gametest.v1.FabricGameTest;
import net.fabricmc.loader.api.FabricLoader;
import net.ledok.deathshelperld.death_info.DeathInfo;
import net.ledok.deathshelperld.death_info.properties.ExtraItemsProperty;
import net.ledok.deathshelperld.server.DeathsHelperLdServer;
import net.ledok.deathshelperld.server.ServerDeathLogStorage;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;

import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Death record to disk and back into a real player: {@code ./gradlew :fabric:runGametest}, and with
 * {@code -PtestMods=<jar>,...} with Inventory_LD against its inventory with places behind Minecraft's 41. The extra-stack test
 * covers both: with such an inventory everything goes back in, without it the rest lies at the player.
 */
public final class RestoreGameTests implements FabricGameTest {

    private static final boolean BACKPACK = FabricLoader.getInstance().isModLoaded("inventory_ld");

    /** {@code GRAVES_KEEP=1}: Graves_LD's config (build/gametest/config/yigd.json) keeps slots 0-8 and 36-39, as on live. */
    private static final boolean KEEPS = System.getenv("GRAVES_KEEP") != null;

    private static ServerPlayer player(GameTestHelper helper) {
        var player = helper.makeMockServerPlayerInLevel();
        player.setGameMode(GameType.SURVIVAL);
        player.getInventory().clearContent();
        return player;
    }

    private static ItemStack sword(int number) {
        var stack = new ItemStack(Items.IRON_SWORD);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal("sword " + number));
        stack.setDamageValue(number % 200);
        return stack;
    }

    /** Saved as "Owner" (who may pick it up) and an age that never reaches despawning. */
    private static boolean hasOwnerAndStays(ItemEntity item) {
        var tag = item.saveWithoutId(new net.minecraft.nbt.CompoundTag());
        return tag.hasUUID("Owner") && tag.getShort("Age") == Short.MIN_VALUE;
    }

    /** By item and all of its data, so a lost enchantment or name counts as a lost item. */
    private static void count(Map<String, Integer> into, ItemStack stack) {
        if (stack.isEmpty()) return;
        // sorted: the same data can come back in another order
        var data = stack.getComponentsPatch().entrySet().stream().map(Object::toString).sorted().toList();
        into.merge(stack.getItem() + " " + data, stack.getCount(), Integer::sum);
    }

    private static Map<String, Integer> contents(Inventory inventory) {
        var all = new TreeMap<String, Integer>();
        for (int i = 0; i < inventory.getContainerSize(); i++) count(all, inventory.getItem(i));
        return all;
    }

    private static String difference(Map<String, Integer> expected, Map<String, Integer> actual) {
        var missing = new TreeMap<>(expected);
        missing.entrySet().removeAll(actual.entrySet());
        var surplus = new TreeMap<>(actual);
        surplus.entrySet().removeAll(expected.entrySet());
        return "missing " + missing + ", surplus " + surplus;
    }

    /** The newest entry as a restart would read it from disk. */
    private static void readBack(GameTestHelper helper, ServerPlayer player, java.util.function.Consumer<DeathInfo> then) {
        var read = new AtomicReference<DeathInfo>();
        new ServerDeathLogStorage(helper.getLevel().getServer()).withDeathInfoList(player.getUUID(), list -> read.set(list.getLast()));
        helper.succeedWhen(() -> {
            helper.assertTrue(read.get() != null, "log read");
            then.accept(read.get());
            player.connection.disconnect(Component.literal("test done"));
        });
    }

    @GameTest(template = EMPTY_STRUCTURE)
    public void normalInventory(GameTestHelper helper) {
        var player = player(helper);
        var inventory = player.getInventory();
        for (int i = 0; i < 36; i++) inventory.setItem(i, i % 5 == 0 ? ItemStack.EMPTY : sword(i));
        inventory.armor.set(3, new ItemStack(Items.IRON_HELMET));
        inventory.offhand.set(0, new ItemStack(Items.SHIELD));
        var before = new ItemStack[41];
        for (int i = 0; i < 41; i++) before[i] = inventory.getItem(i).copy();

        new ServerDeathLogStorage(helper.getLevel().getServer()).store(Component.literal("test"), player);
        inventory.clearContent();
        inventory.setItem(0, new ItemStack(Items.DIRT));

        readBack(helper, player, info -> {
            helper.assertTrue(info.getProperty(ExtraItemsProperty.KEY).isEmpty(), "nothing extra");
            helper.assertTrue(info.restore(player) == 0, "nothing dropped");
            for (int i = 0; i < 41; i++) helper.assertTrue(ItemStack.matches(before[i], inventory.getItem(i)), "place " + i + ": " + inventory.getItem(i));
        });
    }

    @GameTest(template = EMPTY_STRUCTURE)
    public void extraStacks(GameTestHelper helper) {
        var player = player(helper);
        var inventory = player.getInventory();
        for (int i = 0; i < 36; i++) inventory.setItem(i, sword(i));
        inventory.armor.set(3, new ItemStack(Items.IRON_HELMET));
        inventory.offhand.set(0, new ItemStack(Items.SHIELD));
        if (BACKPACK) for (int i = 41; i < 1000; i++) inventory.setItem(i, i % 2 == 0 ? sword(i) : new ItemStack(Items.COBBLESTONE, 64));
        helper.assertTrue(inventory.getContainerSize() == (BACKPACK ? 1000 : 41), "places: " + inventory.getContainerSize());
        var before = contents(inventory);

        long start = System.nanoTime();
        new ServerDeathLogStorage(helper.getLevel().getServer()).store(Component.literal("test"), player);
        System.out.println("[restore-test] recording " + inventory.getContainerSize() + " places took " + (System.nanoTime() - start) / 1000 + " us");
        inventory.clearContent();
        inventory.setItem(0, new ItemStack(Items.DIRT));

        readBack(helper, player, info -> {
            int extra = info.getProperty(ExtraItemsProperty.KEY).map(property -> ((ExtraItemsProperty) property).displayedItems().size()).orElse(0);
            helper.assertTrue(extra == (BACKPACK ? 959 : 0), "extra recorded: " + extra);
            helper.assertTrue(info.restore(player) == 0, "nothing dropped");
            helper.assertTrue(contents(inventory).equals(before), "every item is back");
            player.tick();
            helper.assertTrue(contents(inventory).equals(before), "also after a tick");
        });
    }

    /** A record with more stacks than the inventory holds, made by hand: the state after the other mod was removed. */
    @GameTest(template = EMPTY_STRUCTURE)
    public void recordLargerThanTheInventory(GameTestHelper helper) {
        var player = player(helper);
        var inventory = player.getInventory();
        for (int i = 0; i < 36; i++) if (i != 20) inventory.setItem(i, sword(i));
        var storage = new ServerDeathLogStorage(helper.getLevel().getServer());
        var registries = helper.getLevel().registryAccess();
        var tag = storage.snapshot(player, "test", "test").encode(registries);
        var extra = new net.minecraft.nbt.ListTag();
        for (int i = 100; i < 110; i++) extra.add(sword(i).save(registries));
        var property = new net.minecraft.nbt.CompoundTag();
        property.putString("type", "deathshelper_ld:extra_items");
        property.put(ExtraItemsProperty.ITEMS_TAG, extra);
        tag.getCompound("properties").put(ExtraItemsProperty.KEY, property);

        player.setGameMode(GameType.CREATIVE); // where Inventory.add deletes what does not fit
        int dropped = DeathInfo.decode(tag, registries).restore(player);
        helper.assertTrue(dropped == (BACKPACK ? 0 : 9), "dropped " + dropped);

        var found = contents(inventory);
        var items = player.serverLevel().getEntitiesOfClass(ItemEntity.class, player.getBoundingBox().inflate(5), RestoreGameTests::hasOwnerAndStays);
        helper.assertTrue(items.size() == dropped, "lying at the player: " + items.size());
        items.forEach(item -> count(found, item.getItem()));
        items.forEach(ItemEntity::discard);
        var expected = new TreeMap<String, Integer>();
        for (int i = 0; i < 36; i++) if (i != 20) count(expected, sword(i));
        for (int i = 100; i < 110; i++) count(expected, sword(i));
        helper.assertTrue(found.equals(expected), "every sword once: " + found);
        player.connection.disconnect(Component.literal("test done"));
        helper.succeed();
    }

    /** {@code add}: what the player holds stays, the death's items and XP come on top. */
    @GameTest(template = EMPTY_STRUCTURE, timeoutTicks = 200)
    public void commandThatAdds(GameTestHelper helper) throws ReflectiveOperationException {
        if (FabricLoader.getInstance().isModLoaded("yigd")) {
            helper.succeed(); // refuses: there is no grave for a death that never happened (see addAfterADeath)
            return;
        }
        var player = player(helper);
        var inventory = player.getInventory();
        fill(inventory, 10, 0);
        player.setExperienceLevels(10);
        player.containerMenu.setCarried(new ItemStack(Items.GOLD_INGOT, 7));
        startLog(helper);
        log.store(Component.literal("test"), player);
        player.containerMenu.setCarried(ItemStack.EMPTY);

        var expected = contents(inventory);
        count(expected, new ItemStack(Items.GOLD_INGOT, 7));
        inventory.clearContent();
        inventory.setItem(3, new ItemStack(Items.DIRT, 5));
        count(expected, new ItemStack(Items.DIRT, 5));
        player.setExperienceLevels(0);

        var commands = helper.getLevel().getServer().getCommands();
        helper.startSequence()
                .thenExecute(() -> commands.performPrefixedCommand(staff(player), "deaths restore @p 0 add"))
                .thenWaitUntil(() -> helper.assertTrue(contents(inventory).equals(expected), "both; " + difference(expected, contents(inventory))))
                .thenExecute(() -> helper.assertTrue(inventory.getItem(3).is(Items.DIRT), "not moved"))
                .thenExecute(() -> helper.assertTrue(player.experienceLevel == 10, "levels: " + player.experienceLevel))
                .thenExecute(() -> commands.performPrefixedCommand(staff(player), "deaths restore @p 0 add"))
                .thenExecuteAfter(5, () -> helper.assertTrue(contents(inventory).equals(expected), "a second one is refused"))
                .thenExecute(() -> player.connection.disconnect(Component.literal("test done")))
                .thenSucceed();
    }

    /** The "Add" button's request, as the server gets it: only from staff, and only once per death. */
    @GameTest(template = EMPTY_STRUCTURE, timeoutTicks = 200)
    public void addFromTheScreen(GameTestHelper helper) throws ReflectiveOperationException {
        if (FabricLoader.getInstance().isModLoaded("yigd")) {
            helper.succeed(); // no grave for a death that never happened, see commandThatAdds
            return;
        }
        var player = player(helper);
        var inventory = player.getInventory();
        fill(inventory, 5, 0);
        var expected = contents(inventory);
        startLog(helper);
        log.store(Component.literal("test"), player);
        inventory.clearContent();
        inventory.setItem(3, new ItemStack(Items.DIRT, 5));
        var held = contents(inventory);
        count(expected, new ItemStack(Items.DIRT, 5));

        var payload = new net.ledok.deathshelperld.network.DeathLogPackets.AddRequest[1];
        log.withDeathInfoList(player.getUUID(), list -> payload[0] = new net.ledok.deathshelperld.network.DeathLogPackets.AddRequest(player.getUUID(), 0, list.get(0).fingerprint()));
        var players = helper.getLevel().getServer().getPlayerList();
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(payload[0] != null, "log read"))
                .thenExecute(() -> DeathsHelperLdServer.handleAddRequest(player, payload[0]))
                .thenExecuteAfter(3, () -> helper.assertTrue(contents(inventory).equals(held), "not without the permission"))
                .thenExecute(() -> {
                    // not op(): on a game test server that means level 0
                    players.getOps().add(new net.minecraft.server.players.ServerOpListEntry(player.getGameProfile(), 4, false));
                    DeathsHelperLdServer.handleAddRequest(player, payload[0]);
                })
                .thenWaitUntil(() -> helper.assertTrue(contents(inventory).equals(expected), "both; " + difference(expected, contents(inventory))))
                .thenExecute(() -> DeathsHelperLdServer.handleAddRequest(player, payload[0]))
                .thenExecuteAfter(3, () -> {
                    helper.assertTrue(contents(inventory).equals(expected), "a second one is refused");
                    players.deop(player.getGameProfile());
                    player.connection.disconnect(Component.literal("test done"));
                })
                .thenSucceed();
    }

    /** Dies with Graves_LD, then gets the items added to what they picked up since: the grave is emptied, nothing doubled. */
    @GameTest(template = EMPTY_STRUCTURE, timeoutTicks = 200)
    public void addAfterADeath(GameTestHelper helper) throws ReflectiveOperationException {
        if (!FabricLoader.getInstance().isModLoaded("yigd")) {
            helper.succeed();
            return;
        }
        startLog(helper);
        var player = player(helper);
        player.moveTo(helper.absoluteVec(new net.minecraft.world.phys.Vec3(1.5, 2, 1.5)));
        fill(player.getInventory(), 20, 0);
        var expected = contents(player.getInventory());
        // 1.0.7+ can say what the player kept, and takes the cursor item; with an older version adding is refused
        boolean knowsKept = java.util.Arrays.stream(Class.forName("com.b1n_ry.yigd.api.GraveRestoreApi").getMethods()).anyMatch(method -> method.getName().equals("keptItems"));
        if (knowsKept) {
            player.containerMenu.setCarried(new ItemStack(Items.GOLD_INGOT, 7));
            count(expected, new ItemStack(Items.GOLD_INGOT, 7));
        }
        player.kill();
        var alive = helper.getLevel().getServer().getPlayerList().respawn(player, false, net.minecraft.world.entity.Entity.RemovalReason.KILLED);
        alive.moveTo(helper.absoluteVec(new net.minecraft.world.phys.Vec3(1.5, 2, 1.5)));
        helper.assertTrue(contents(alive.getInventory()).size() == (KEEPS ? 9 : 0), "kept at the death: " + contents(alive.getInventory()));
        if (KEEPS && knowsKept) {
            // used since the respawn: still the kept one, not to be given again
            var worn = alive.getInventory().getItem(4);
            expected.remove(worn.getItem() + " " + worn.getComponentsPatch().entrySet().stream().map(Object::toString).sorted().toList());
            worn.setDamageValue(worn.getDamageValue() + 50);
            count(expected, worn);
        }
        alive.getInventory().setItem(30, new ItemStack(Items.DIRT, 5));
        var held = contents(alive.getInventory());
        if (!knowsKept) {
            expected.clear();
            expected.putAll(held);
        } else count(expected, new ItemStack(Items.DIRT, 5));

        var commands = helper.getLevel().getServer().getCommands();
        helper.startSequence()
                .thenExecute(() -> commands.performPrefixedCommand(staff(alive), "deaths restore @p 0 add"))
                .thenWaitUntil(() -> helper.assertTrue(contents(alive.getInventory()).equals(expected), "once; " + difference(expected, contents(alive.getInventory()))))
                .thenExecuteAfter(5, () -> helper.assertTrue(contents(alive.getInventory()).equals(expected), "still, some ticks later"))
                .thenExecute(() -> alive.connection.disconnect(Component.literal("test done")))
                .thenSucceed();
    }

    /** Staff restore while the player is on the death screen: refused, so the respawn loses nothing, and it works afterwards. */
    @GameTest(template = EMPTY_STRUCTURE, timeoutTicks = 200)
    public void restoreWaitsForTheRespawn(GameTestHelper helper) throws ReflectiveOperationException {
        startLog(helper);
        var player = player(helper);
        player.moveTo(helper.absoluteVec(new net.minecraft.world.phys.Vec3(1.5, 2, 1.5)));
        fill(player.getInventory(), 20, 0);
        var died = contents(player.getInventory());
        var server = helper.getLevel().getServer();
        var alive = new ServerPlayer[1];
        player.kill();
        var carried = contents(player.getInventory());
        helper.startSequence()
                .thenExecute(() -> server.getCommands().performPrefixedCommand(staff(player), "deaths restore @p latest"))
                .thenExecuteAfter(5, () -> {
                    var reply = LAST_REPLY.get(player.getUUID());
                    helper.assertTrue(reply != null && reply.contains("respawn first"), "refused because of the death screen, not: " + reply);
                    helper.assertTrue(contents(player.getInventory()).equals(carried), "nothing given to the dead player");
                    var restored = new boolean[1];
                    log.withDeathInfoList(player.getUUID(), list -> restored[0] = list.getLast().isRestored() || list.getLast().isSnapshot());
                    helper.assertFalse(restored[0], "not marked as restored");
                    alive[0] = server.getPlayerList().respawn(player, false, net.minecraft.world.entity.Entity.RemovalReason.KILLED);
                    alive[0].moveTo(helper.absoluteVec(new net.minecraft.world.phys.Vec3(1.5, 2, 1.5)));
                    server.getCommands().performPrefixedCommand(staff(alive[0]), "deaths restore @p latest");
                })
                .thenWaitUntil(() -> helper.assertTrue(contents(alive[0].getInventory()).equals(died), "everything, once; " + difference(died, contents(alive[0].getInventory()))))
                .thenExecute(() -> alive[0].connection.disconnect(Component.literal("test done")))
                .thenSucceed();
    }

    /** With Inventory_LD 0.2.0+: the weapon of slot B comes back to slot B; without slots by then, into the backpack. */
    @GameTest(template = EMPTY_STRUCTURE, timeoutTicks = 200)
    public void weaponSlots(GameTestHelper helper) throws ReflectiveOperationException {
        java.lang.reflect.Method turn;
        try {
            // a mock player's client doesn't know the slots, so Inventory_LD never gives it any (and takes them away again
            // within ticks): turned on by hand, and each step done within one tick
            turn = Class.forName("net.ledok.inventory_ld.core.WeaponSlots").getMethod("on", Inventory.class, boolean.class);
        } catch (ClassNotFoundException e) {
            System.out.println("[restore-test] no weapon slots, test skipped");
            helper.succeed();
            return;
        }
        var player = player(helper);
        var inventory = player.getInventory();
        startLog(helper);
        turn.invoke(null, inventory, true);
        inventory.setItem(42, new ItemStack(Items.IRON_SWORD));
        inventory.setItem(43, new ItemStack(Items.COBBLESTONE, 5));
        var before = contents(inventory);
        log.store(Component.literal("test"), player);
        inventory.clearContent();

        var loaded = new boolean[1];
        log.withDeathInfoList(player.getUUID(), list -> loaded[0] = true);
        var commands = helper.getLevel().getServer().getCommands();
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(loaded[0], "log read"))
                .thenExecute(() -> {
                    try {
                        turn.invoke(null, inventory, true);
                        commands.performPrefixedCommand(staff(player), "deaths restore @p 0");
                        helper.assertTrue(contents(inventory).equals(before), "everything once; " + difference(before, contents(inventory)));
                        helper.assertTrue(inventory.getItem(41).isEmpty() && inventory.getItem(42).is(Items.IRON_SWORD), "slot B: " + inventory.getItem(42));
                        turn.invoke(null, inventory, false);
                        commands.performPrefixedCommand(staff(player), "deaths restore @p 0 force");
                        helper.assertTrue(contents(inventory).equals(before) && inventory.getContainerSize() == 43, "without slots, in the backpack: " + contents(inventory));
                    } catch (ReflectiveOperationException e) {
                        throw new IllegalStateException(e);
                    }
                })
                .thenExecute(() -> player.connection.disconnect(Component.literal("test done")))
                .thenSucceed();
    }

    /**
     * The staff command itself, on a player who holds (extra) stacks by then: they get the death's items, what they held
     * is in the snapshot, and restoring that one brings it back. Nothing is lost or doubled either way.
     */
    @GameTest(template = EMPTY_STRUCTURE, timeoutTicks = 200)
    public void commandOverAFullInventory(GameTestHelper helper) throws ReflectiveOperationException {
        var player = player(helper);
        var inventory = player.getInventory();
        int places = BACKPACK ? 341 : 36;
        fill(inventory, places, 0);
        var died = contents(inventory);

        startLog(helper);
        log.store(Component.literal("test"), player);

        inventory.clearContent();
        fill(inventory, places - 10, 1000);
        var held = contents(inventory);

        var commands = helper.getLevel().getServer().getCommands();
        var staff = staff(player);
        helper.startSequence()
                .thenExecute(() -> commands.performPrefixedCommand(staff, "deaths restore @p 0"))
                .thenWaitUntil(() -> helper.assertTrue(contents(inventory).equals(died), "the death's items, all of them"))
                .thenExecuteAfter(5, () -> helper.assertTrue(contents(inventory).equals(died), "still, some ticks later"))
                .thenExecute(() -> commands.performPrefixedCommand(staff, "deaths restore @p 0"))
                .thenExecuteAfter(5, () -> helper.assertTrue(contents(inventory).equals(died), "a second restore is refused"))
                .thenExecute(() -> commands.performPrefixedCommand(staff, "deaths restore @p 1"))
                .thenWaitUntil(() -> helper.assertTrue(contents(inventory).equals(held), "the snapshot: what they held before"))
                .thenExecute(() -> player.connection.disconnect(Component.literal("test done")))
                .thenSucceed();
    }

    private static void fill(Inventory inventory, int places, int firstNumber) {
        for (int i = 0; i < places; i++) if (i < 36 || i >= 41) inventory.setItem(i, sword(firstNumber + i));
    }

    private static ServerDeathLogStorage log;

    /** A game test server is no dedicated one, so the mod has not started its log there. */
    private static void startLog(GameTestHelper helper) throws ReflectiveOperationException {
        if (log != null) return;
        log = new ServerDeathLogStorage(helper.getLevel().getServer());
        var field = DeathsHelperLdServer.class.getDeclaredField("storage");
        field.setAccessible(true);
        field.set(null, log);
    }

    /** What a command run as {@link #staff} said last, by player: tests run at the same time. */
    private static final Map<java.util.UUID, String> LAST_REPLY = new java.util.HashMap<>();

    private static CommandSourceStack staff(ServerPlayer player) {
        return player.createCommandSourceStack().withPermission(4).withSource(new CommandSource() {
            @Override
            public void sendSystemMessage(Component message) {
                LAST_REPLY.put(player.getUUID(), message.getString());
                System.out.println("[restore-test] " + message.getString());
            }

            @Override
            public boolean acceptsSuccess() {
                return true;
            }

            @Override
            public boolean acceptsFailure() {
                return true;
            }

            @Override
            public boolean shouldInformAdmins() {
                return false;
            }
        });
    }

    /** With Graves_LD: a real death makes a real grave; the restore empties it and the player has every item once. */
    @GameTest(template = EMPTY_STRUCTURE, timeoutTicks = 200)
    public void graveOfThisDeath(GameTestHelper helper) throws ReflectiveOperationException {
        dieAndRestore(helper, false);
    }

    /** The same with an entry like 1.0.5 left it: no extra stacks, and one more stack gone. The grave still has them all. */
    @GameTest(template = EMPTY_STRUCTURE, timeoutTicks = 200)
    public void graveHoldsMoreThanTheEntry(GameTestHelper helper) throws ReflectiveOperationException {
        dieAndRestore(helper, true);
    }

    private static void dieAndRestore(GameTestHelper helper, boolean poorerEntry) throws ReflectiveOperationException {
        if (!FabricLoader.getInstance().isModLoaded("yigd")) {
            helper.succeed();
            return;
        }
        startLog(helper);
        var player = player(helper);
        player.moveTo(helper.absoluteVec(new net.minecraft.world.phys.Vec3(1.5, 2, 1.5)));
        fill(player.getInventory(), BACKPACK ? 341 : 36, 0);
        player.getInventory().offhand.set(0, new ItemStack(Items.SHIELD));
        var died = contents(player.getInventory());

        player.kill();
        helper.assertTrue(player.isDeadOrDying() && (KEEPS || contents(player.getInventory()).isEmpty()), "died, everything went into the grave");
        var alive = helper.getLevel().getServer().getPlayerList().respawn(player, false, net.minecraft.world.entity.Entity.RemovalReason.KILLED);
        helper.assertTrue(contents(alive.getInventory()).size() == (KEEPS ? 9 : 0), "respawned with what is kept: " + contents(alive.getInventory()));
        // away from the spawn point, where players of other tests stand: the command takes the nearest player
        alive.moveTo(helper.absoluteVec(new net.minecraft.world.phys.Vec3(1.5, 2, 1.5)));

        var registries = helper.getLevel().registryAccess();
        var ready = new boolean[1];
        log.withDeathInfoList(alive.getUUID(), list -> {
            if (poorerEntry) {
                var tag = list.get(0).encode(registries);
                var properties = tag.getCompound("properties");
                properties.remove(ExtraItemsProperty.KEY);
                properties.getCompound(DeathInfo.INVENTORY_KEY).getList("items", net.minecraft.nbt.Tag.TAG_COMPOUND).set(20, new net.minecraft.nbt.CompoundTag());
                list.set(0, DeathInfo.decode(tag, registries));
            }
            ready[0] = true;
        });

        var commands = helper.getLevel().getServer().getCommands();
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(ready[0], "log read"))
                .thenExecute(() -> commands.performPrefixedCommand(staff(alive), "deaths restore @p 0"))
                .thenWaitUntil(() -> helper.assertTrue(contents(alive.getInventory()).equals(died), "every item, once; " + difference(died, contents(alive.getInventory()))))
                .thenExecuteAfter(5, () -> helper.assertTrue(contents(alive.getInventory()).equals(died), "still, some ticks later"))
                .thenExecute(() -> commands.performPrefixedCommand(staff(alive), "deaths restore @p 0 force"))
                .thenExecuteAfter(2, () -> helper.assertTrue(contents(alive.getInventory()).size() == died.size() - (poorerEntry ? (BACKPACK ? 301 : 1) : 0), "the grave is empty: a forced repeat has only the entry's items"))
                .thenExecute(() -> alive.connection.disconnect(Component.literal("test done")))
                .thenSucceed();
    }
}
