package net.ledok.deathshelperld.death_info.properties;

import net.ledok.deathshelperld.DeathsHelperLd;
import net.ledok.deathshelperld.DeathsHelperText;
import net.ledok.deathshelperld.death_info.DeathInfoPropertyType;
import net.ledok.deathshelperld.death_info.ItemListProperty;
import net.ledok.deathshelperld.death_info.RestorableDeathInfoProperty;
import net.ledok.deathshelperld.death_info.StackPool;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The stacks in places of the player inventory beyond Minecraft's own 41, which {@link InventoryProperty} records. Some
 * mods add such places (Prisms_LD's backpack numbers them from 41 on); they are only "one more", so the stacks are kept
 * as a list without gaps and go back to wherever the inventory takes them.
 *
 * <p>A property of its own rather than a part of {@link InventoryProperty}: versions before 1.0.6 keep a property they
 * don't know as it is when they save a log again, but would lose an unknown field of a known one.
 */
public class ExtraItemsProperty implements RestorableDeathInfoProperty, ItemListProperty {

    public static final String KEY = "extra_items";
    /**
     * The same kind of property under another key: the stack the player held on the cursor. It is in no inventory;
     * Minecraft drops it when the player respawns. 1.0.6 knows the type, so it shows and restores it as well.
     */
    public static final String CURSOR_KEY = "cursor_item";
    public static final String ITEMS_TAG = "items";
    /** Where in {@link #items} the weapons of Inventory_LD's weapon slots are, A then B; -1 for an empty slot. Absent without weapons. */
    public static final String WEAPONS_TAG = "weapon_slots";
    public static final String CURSOR_TAG = "cursor";
    /** Only on the wire: how many stacks were left out ({@link #omitted()}). */
    public static final String OMITTED_TAG = "omitted";

    private final NonNullList<ItemStack> items;
    private final int omitted;
    // stacks of absent mods by index, kept verbatim like InventoryProperty does
    private final Map<Integer, CompoundTag> unreadable;
    private final int[] weapons;
    private final boolean cursor;

    private ExtraItemsProperty(NonNullList<ItemStack> items, int omitted, Map<Integer, CompoundTag> unreadable, int[] weapons, boolean cursor) {
        this.weapons = weapons;
        this.cursor = cursor;
        this.items = items;
        this.omitted = omitted;
        this.unreadable = unreadable;
    }

    /** Copies every stack that is not in one of Minecraft's places: longer vanilla lists, then places behind them all. */
    public ExtraItemsProperty(Inventory inventory) {
        this(inventory, WeaponSlots.of(inventory.player));
    }

    /** @param weaponSlots which places of the inventory are weapon slots */
    ExtraItemsProperty(Inventory inventory, int[] weaponSlots) {
        this(NonNullList.create(), 0, Map.of(), new int[weaponSlots.length], false);
        Arrays.fill(weapons, -1);
        addBeyond(inventory.items, InventoryProperty.MAIN_SLOTS);
        addBeyond(inventory.armor, InventoryProperty.ARMOR_SLOTS);
        addBeyond(inventory.offhand, 1);

        int own = inventory.items.size() + inventory.armor.size() + inventory.offhand.size();
        for (int i = own; i < inventory.getContainerSize(); i++) {
            var stack = inventory.getItem(i);
            for (int slot = 0; slot < weaponSlots.length; slot++) {
                if (weaponSlots[slot] == i && !stack.isEmpty()) weapons[slot] = items.size();
            }
            add(stack);
        }
    }

    /** The stack on the cursor, as the entry's {@link #CURSOR_KEY}. */
    public static ExtraItemsProperty cursor(ItemStack stack) {
        var property = new ExtraItemsProperty(NonNullList.create(), 0, Map.of(), new int[0], true);
        property.add(stack);
        return property;
    }

    private void addBeyond(NonNullList<ItemStack> places, int from) {
        for (int i = from; i < places.size(); i++) add(places.get(i));
    }

    private void add(ItemStack stack) {
        if (!stack.isEmpty()) items.add(stack.copy());
    }

    public boolean isEmpty() {
        return items.isEmpty() && omitted == 0;
    }

    @Override
    public DeathInfoPropertyType<?> getType() {
        return Type.INSTANCE;
    }

    @Override
    public Component getName() {
        return cursor ? DeathInfoPropertyType.decorateName(DeathsHelperText.translatable("deathshelper_ld.property.cursor_item")) : RestorableDeathInfoProperty.super.getName();
    }

    @Override
    public Component formatted() {
        return DeathsHelperText.translatable("deathshelper_ld.property.extra_items.value", items.size() + omitted);
    }

    @Override
    public String toSearchableString() {
        var builder = new StringBuilder();
        displayedItems().forEach(stack -> builder.append(stack.getHoverName().getString()).append(' '));
        return builder.toString();
    }

    @Override
    public List<ItemStack> displayedItems() {
        return items.stream().filter(stack -> !stack.isEmpty()).toList();
    }

    /** How many stacks the server left out of this copy to fit it into one packet; 0 for anything read from a log. */
    public int omitted() {
        return omitted;
    }

    /** Logged stacks whose item or components don't exist in this game; kept in the file as is. */
    public int unreadableItemCount() {
        return unreadable.size();
    }

    /**
     * Runs after {@link InventoryProperty#restore}, which clears the inventory. Weapons go back to their slots if the
     * player has them and they are empty, the rest behind the last place. Stacks the inventory has no place for (the mod that
     * held them is gone) drop at the player, who alone can pick them up; they don't despawn, however long that takes.
     */
    @Override
    public int restore(ServerPlayer player) {
        return add(player, new StackPool(List.of()));
    }

    @Override
    public int add(ServerPlayer player, StackPool kept) {
        return give(player, addWeapons(player.getInventory(), WeaponSlots.of(player), kept));
    }

    /** Puts the weapons into their slots; returns the other stacks, without what was kept. */
    List<ItemStack> addWeapons(Inventory inventory, int[] weaponSlots, StackPool kept) {
        var left = new ArrayList<ItemStack>();
        for (int i = 0; i < items.size(); i++) {
            var stack = kept.without(items.get(i));
            if (!stack.isEmpty() && !putIntoSlot(inventory, weaponSlots, i, stack)) left.add(stack);
        }
        return left;
    }

    private boolean putIntoSlot(Inventory inventory, int[] weaponSlots, int item, ItemStack stack) {
        for (int slot = 0; slot < Math.min(weapons.length, weaponSlots.length); slot++) {
            int place = weaponSlots[slot];
            if (weapons[slot] != item || place >= inventory.getContainerSize() || !inventory.getItem(place).isEmpty()) continue;
            inventory.setItem(place, stack);
            return inventory.getItem(place) == stack;
        }
        return false;
    }

    /** Hands copies of the stacks to the player, on top of what they have; returns how many had to be dropped (see {@link #restore}). */
    public static int give(ServerPlayer player, List<ItemStack> stacks) {
        var homeless = place(player.getInventory(), stacks);
        for (var stack : homeless) {
            var item = player.drop(stack, false);
            if (item == null) {
                DeathsHelperLd.LOGGER.error("Could not drop {} at {}, for whom it was restored; it is still in their death log", stack, player.getName().getString());
                continue;
            }
            item.setTarget(player.getUUID());
            item.setUnlimitedLifetime();
        }
        return homeless.size();
    }

    /** Adds the stacks to what the inventory has; returns those it has no place for. */
    List<ItemStack> restoreInto(Inventory inventory) {
        return place(inventory, displayedItems());
    }

    private static List<ItemStack> place(Inventory inventory, List<ItemStack> stacks) {
        var homeless = new ArrayList<ItemStack>();
        for (var logged : stacks) {
            // copied: the restored stack must never be the logged instance
            var stack = logged.copy();
            if (addPlace(inventory, stack)) continue;

            // not Inventory.add: with a full inventory that deletes the stack of a creative player
            int free = inventory.getFreeSlot();
            if (free >= 0) inventory.items.set(free, stack);
            else homeless.add(stack);
        }
        inventory.setChanged();
        return homeless;
    }

    /** Puts the stack behind the last place, if this inventory can grow; Minecraft's own ignores such a place number. */
    private static boolean addPlace(Inventory inventory, ItemStack stack) {
        int place = inventory.getContainerSize();
        inventory.setItem(place, stack);
        return place < inventory.getContainerSize() && inventory.getItem(place) == stack;
    }

    public static class Type extends DeathInfoPropertyType<ExtraItemsProperty> {

        public static final Type INSTANCE = new Type();

        private Type() {
            super("deathshelper_ld.property.extra_items", DeathsHelperLd.id("extra_items"));
        }

        @Override
        public boolean displayedInInfoView() {
            return true;
        }

        @Override
        public boolean includedInSummary() {
            return false;
        }

        @Override
        public CompoundTag encode(ExtraItemsProperty property, HolderLookup.Provider registries) {
            var tag = new CompoundTag();
            tag.put(ITEMS_TAG, InventoryProperty.encodeStacks(property.items, property.unreadable, registries));
            if (property.omitted > 0) tag.putInt(OMITTED_TAG, property.omitted);
            if (Arrays.stream(property.weapons).anyMatch(item -> item >= 0)) tag.putIntArray(WEAPONS_TAG, property.weapons);
            if (property.cursor) tag.putBoolean(CURSOR_TAG, true);
            return tag;
        }

        @Override
        public ExtraItemsProperty decode(CompoundTag tag, HolderLookup.Provider registries) {
            var unreadable = new HashMap<Integer, CompoundTag>();
            var items = InventoryProperty.decodeStacks(tag.getList(ITEMS_TAG, Tag.TAG_COMPOUND), unreadable, registries);
            return new ExtraItemsProperty(items, tag.getInt(OMITTED_TAG), unreadable, tag.getIntArray(WEAPONS_TAG), tag.getBoolean(CURSOR_TAG));
        }
    }
}
