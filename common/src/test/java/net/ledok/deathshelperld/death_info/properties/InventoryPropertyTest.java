package net.ledok.deathshelperld.death_info.properties;

import net.ledok.deathshelperld.death_info.DeathInfo;
import net.ledok.deathshelperld.death_info.StackPool;
import net.minecraft.SharedConstants;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.nbt.TagParser;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** A death record keeps and returns every stack, also those in places other mods add behind Minecraft's 41. */
class InventoryPropertyTest {

    private static HolderLookup.Provider registries;

    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        registries = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
    }

    /** Like Prisms_LD's backpack: places from 41 on, as many as are used. */
    private static final class GrowingInventory extends Inventory {
        final NonNullList<ItemStack> extra = NonNullList.create();

        GrowingInventory() {
            super(null);
        }

        @Override
        public int getContainerSize() {
            return super.getContainerSize() + extra.size();
        }

        @Override
        public ItemStack getItem(int place) {
            return place < 41 ? super.getItem(place) : place - 41 < extra.size() ? extra.get(place - 41) : ItemStack.EMPTY;
        }

        @Override
        public void setItem(int place, ItemStack stack) {
            if (place < 41) {
                super.setItem(place, stack);
                return;
            }
            while (extra.size() <= place - 41) extra.add(ItemStack.EMPTY);
            extra.set(place - 41, stack);
        }

        @Override
        public void clearContent() {
            super.clearContent();
            extra.clear();
        }
    }

    /** Every place filled with a different amount: place i holds i + 1 (armor: one piece). */
    private static <I extends Inventory> I fill(I inventory, int places) {
        for (int i = 0; i < places; i++) inventory.setItem(i, i >= 36 && i < 40 ? new ItemStack(Items.IRON_HELMET) : new ItemStack(Items.STONE, i % 64 + 1));
        return inventory;
    }

    /** What {@code BaseDeathLogStorage#capture} records of an inventory, as an entry's NBT. */
    private static CompoundTag record(Inventory inventory) {
        var info = new DeathInfo();
        info.setProperty(DeathInfo.INVENTORY_KEY, new InventoryProperty(inventory));
        var extra = new ExtraItemsProperty(inventory);
        if (!extra.isEmpty()) info.setProperty(ExtraItemsProperty.KEY, extra);
        return info.encode(registries);
    }

    private static List<ItemStack> extraOf(DeathInfo info) {
        return info.getProperty(ExtraItemsProperty.KEY).map(property -> ((ExtraItemsProperty) property).displayedItems()).orElse(List.of());
    }

    /** {@link DeathInfo#restore} without a player: in the entry's order; returns the stacks without a place. */
    private static List<ItemStack> restore(CompoundTag entry, Inventory target) {
        var homeless = new ArrayList<ItemStack>();
        for (var property : DeathInfo.decode(entry, registries).properties().values()) {
            if (property instanceof InventoryProperty inventory) inventory.restoreInto(target);
            if (property instanceof ExtraItemsProperty extra) homeless.addAll(extra.restoreInto(target));
        }
        return homeless;
    }

    private static int total(Inventory inventory) {
        int sum = 0;
        for (int i = 0; i < inventory.getContainerSize(); i++) sum += inventory.getItem(i).getCount();
        return sum;
    }

    private static void assertSamePlaces(Inventory expected, Inventory actual) {
        assertEquals(expected.getContainerSize(), actual.getContainerSize());
        for (int i = 0; i < expected.getContainerSize(); i++) {
            assertTrue(ItemStack.matches(expected.getItem(i), actual.getItem(i)), "place " + i + ": " + actual.getItem(i));
        }
    }

    @Test
    void normalInventoryIsRecordedAndRestoredAsBefore() {
        var inventory = fill(new Inventory(null), 41);
        var entry = record(inventory);
        assertEquals(Set.of(DeathInfo.INVENTORY_KEY), entry.getCompound("properties").getAllKeys(), "stored as before");

        var target = new Inventory(null);
        target.setItem(3, new ItemStack(Items.DIRT));
        assertTrue(restore(entry, target).isEmpty());
        assertSamePlaces(inventory, target);
    }

    @Test
    void placesBeyondMinecraftsAreRecordedAndRestored() {
        var inventory = fill(new GrowingInventory(), 41 + 300);
        var entry = record(inventory);
        assertEquals(300, extraOf(DeathInfo.decode(entry, registries)).size());

        var target = fill(new GrowingInventory(), 60);
        assertTrue(restore(entry, target).isEmpty());
        assertSamePlaces(inventory, target);
    }

    @Test
    void gapsInTheExtraPlacesAreNotRecorded() {
        var inventory = new GrowingInventory();
        inventory.setItem(45, new ItemStack(Items.STONE, 7));
        assertEquals(1, new ExtraItemsProperty(inventory).displayedItems().size());
    }

    @Test
    void restoredStacksAreNotTheRecordedOnes() {
        var property = new ExtraItemsProperty(fill(new GrowingInventory(), 50));
        var target = new GrowingInventory();
        property.restoreInto(target);
        for (int i = 41; i < 50; i++) target.getItem(i).setCount(0);
        assertEquals(9, property.displayedItems().size(), "the record keeps its own stacks");
    }

    private static final int[] WEAPON_SLOTS = {41, 42};
    private static final StackPool NOTHING = new StackPool(List.of());

    private static ExtraItemsProperty savedAndRead(ExtraItemsProperty property) {
        return ExtraItemsProperty.Type.INSTANCE.decode(ExtraItemsProperty.Type.INSTANCE.encode(property, registries), registries);
    }

    @Test
    void weaponsGoBackToTheirSlots() {
        var inventory = new GrowingInventory();
        inventory.setItem(42, new ItemStack(Items.BOW)); // only slot B: its place in the list is not its slot
        inventory.setItem(43, new ItemStack(Items.STONE, 5));
        var property = savedAndRead(new ExtraItemsProperty(inventory, WEAPON_SLOTS));

        var target = new GrowingInventory();
        target.setItem(42, ItemStack.EMPTY); // the slots exist, empty
        var left = property.addWeapons(target, WEAPON_SLOTS, NOTHING);
        assertTrue(target.getItem(41).isEmpty());
        assertTrue(target.getItem(42).is(Items.BOW));
        assertEquals(1, left.size());
        assertTrue(left.get(0).is(Items.STONE));

        target.setItem(42, new ItemStack(Items.TRIDENT));
        assertEquals(2, property.addWeapons(target, WEAPON_SLOTS, NOTHING).size(), "a used slot is left alone");
        assertTrue(target.getItem(42).is(Items.TRIDENT));
        assertEquals(2, property.addWeapons(new GrowingInventory(), new int[0], NOTHING).size(), "no slots now");
        assertTrue(property.addWeapons(target, WEAPON_SLOTS, new StackPool(List.of(new ItemStack(Items.BOW), new ItemStack(Items.STONE, 5)))).isEmpty(), "kept");
    }

    @Test
    void entriesWithoutWeaponsAreStoredAsIn106() {
        var tag = ExtraItemsProperty.Type.INSTANCE.encode(new ExtraItemsProperty(fill(new GrowingInventory(), 45), new int[0]), registries);
        assertEquals(Set.of(ExtraItemsProperty.ITEMS_TAG), tag.getAllKeys());
    }

    @Test
    void theCursorItemIsReadBack() {
        var info = new DeathInfo();
        info.setProperty(ExtraItemsProperty.CURSOR_KEY, ExtraItemsProperty.cursor(new ItemStack(Items.STONE, 9)));
        var read = (ExtraItemsProperty) DeathInfo.decode(info.encode(registries), registries).getProperty(ExtraItemsProperty.CURSOR_KEY).orElseThrow();
        assertEquals(9, read.displayedItems().get(0).getCount());
        assertEquals(info.encode(registries), DeathInfo.decode(info.encode(registries), registries).encode(registries));
    }

    @Test
    void addingKeepsWhatThePlayerHasAndLeavesOutWhatTheyKept() {
        var inventory = new Inventory(null);
        inventory.setItem(0, new ItemStack(Items.STONE, 10));
        inventory.setItem(1, new ItemStack(Items.BOW));
        inventory.setItem(2, new ItemStack(Items.DIRT, 20));
        inventory.armor.set(3, new ItemStack(Items.IRON_HELMET));
        inventory.offhand.set(0, new ItemStack(Items.SHIELD));

        var target = new Inventory(null);
        target.setItem(0, new ItemStack(Items.APPLE));
        target.armor.set(3, new ItemStack(Items.GOLDEN_HELMET));
        var kept = new StackPool(List.of(new ItemStack(Items.BOW), new ItemStack(Items.DIRT, 5)));
        var left = new InventoryProperty(inventory).addInto(target, kept);

        assertTrue(target.getItem(0).is(Items.APPLE) && target.armor.get(3).is(Items.GOLDEN_HELMET), "untouched");
        assertTrue(target.getItem(1).isEmpty(), "the bow was kept");
        assertEquals(15, target.getItem(2).getCount());
        assertTrue(target.offhand.get(0).is(Items.SHIELD));
        assertEquals(2, left.size(), "stone and iron helmet: " + left);
    }

    @Test
    void levelsAreWorthTheirXp() {
        assertEquals(0, ScoreProperty.points(0, 0));
        assertEquals(7, ScoreProperty.points(1, 0));
        assertEquals(315, ScoreProperty.points(15, 0));
        assertEquals(352, ScoreProperty.points(16, 0));
        assertEquals(394, ScoreProperty.points(17, 0));
        assertEquals(1395, ScoreProperty.points(30, 0));
        assertEquals(1507, ScoreProperty.points(31, 0));
        assertEquals(1628, ScoreProperty.points(32, 0));
        assertEquals(1395 + 56, ScoreProperty.points(30, 0.5f));
        assertEquals(Integer.MAX_VALUE, ScoreProperty.points(Integer.MAX_VALUE, 0));
    }

    /** The mod that held the extra stacks is gone. */
    @Test
    void whatHasNoPlaceFillsFreePlacesAndTheRestIsHandedBack() {
        var inventory = fill(new GrowingInventory(), 41 + 10);
        inventory.setItem(20, ItemStack.EMPTY);
        inventory.setItem(30, ItemStack.EMPTY);

        var target = new Inventory(null);
        var homeless = restore(record(inventory), target);
        assertEquals(8, homeless.size(), "two free places, ten extra stacks");
        assertEquals(total(inventory), total(target) + homeless.stream().mapToInt(ItemStack::getCount).sum(), "no item is lost");
    }

    /** An entry as 1.0.5 (on live since 2026-12-21) writes it, spelled out by hand. */
    @Test
    void entriesOf105LoadAndRestore() throws Exception {
        var items = new StringBuilder();
        for (int i = 0; i < 37; i++) items.append(i == 0 ? "" : ",").append(i == 5 ? "{id:\"minecraft:stone\",count:12}" : i == 36 ? "{id:\"minecraft:shield\",count:1}" : "{}");
        var entry = TagParser.parseTag("{properties:{inventory:{type:\"deathshelper_ld:inventory\",items:[" + items
                + "],armor:[{},{},{},{id:\"minecraft:iron_helmet\",count:1}]},"
                + "time_of_death:{type:\"deathshelper_ld:string\",translation_key:\"deathshelper_ld.property.time_of_death\",data:\"2026-12-21 10:00:00\"},"
                + "game_time:{type:\"deathshelper_ld:game_time\",ticks:123L}}}");

        for (var target : List.of(new Inventory(null), new GrowingInventory())) {
            target.setItem(0, new ItemStack(Items.DIRT));
            assertTrue(restore(entry, target).isEmpty());
            assertEquals(41, target.getContainerSize());
            assertEquals(12 + 1 + 1, total(target));
            assertTrue(target.getItem(5).is(Items.STONE) && target.offhand.get(0).is(Items.SHIELD) && target.armor.get(3).is(Items.IRON_HELMET));
        }
        assertEquals(entry, DeathInfo.decode(entry, registries).encode(registries), "saved again unchanged");
    }

    /** Back to a version that doesn't know the property: it keeps it as unknown, and 1.0.6 later reads it again. */
    @Test
    void olderVersionsKeepTheExtraStacksWhenTheySaveALog() {
        var inventory = fill(new GrowingInventory(), 60);
        var entry = record(inventory);
        var extra = entry.getCompound("properties").getCompound(ExtraItemsProperty.KEY);

        extra.putString("type", "deathshelper_ld:not_known_here"); // what "extra_items" is to 1.0.5
        var rewritten = DeathInfo.decode(entry, registries).encode(registries);
        rewritten.getCompound("properties").getCompound(ExtraItemsProperty.KEY).putString("type", "deathshelper_ld:extra_items");

        var target = new GrowingInventory();
        assertTrue(restore(rewritten, target).isEmpty());
        assertSamePlaces(inventory, target);
    }

    @Test
    void extraStacksOfMissingModsStayInTheRecord() {
        var entry = record(fill(new GrowingInventory(), 43));
        var gone = new CompoundTag();
        gone.putString("id", "some_mod:gone");
        gone.putInt("count", 3);
        entry.getCompound("properties").getCompound(ExtraItemsProperty.KEY).getList(ExtraItemsProperty.ITEMS_TAG, Tag.TAG_COMPOUND).set(0, gone);

        var info = DeathInfo.decode(entry, registries);
        assertEquals(1, ((ExtraItemsProperty) info.getProperty(ExtraItemsProperty.KEY).orElseThrow()).unreadableItemCount());
        assertEquals(1, extraOf(info).size());
        assertEquals(entry, info.encode(registries));
    }
}
