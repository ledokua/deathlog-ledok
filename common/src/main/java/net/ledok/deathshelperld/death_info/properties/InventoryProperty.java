package net.ledok.deathshelperld.death_info.properties;

import net.ledok.deathshelperld.DeathsHelperLd;
import net.ledok.deathshelperld.death_info.DeathInfoPropertyType;
import net.ledok.deathshelperld.death_info.RestorableDeathInfoProperty;
import net.ledok.deathshelperld.death_info.StackPool;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Minecraft's 41 places: main (36), armor, offhand. Places other mods add are in {@link ExtraItemsProperty}. */
public class InventoryProperty implements RestorableDeathInfoProperty {

    /**
     * Written in place of a stack that could not be saved: the item id and count only, under a key the item codec does
     * not know, so the slot loads as unreadable (kept in the file, never restored as a stripped item).
     */
    public static final String UNSAVED_TAG = "deathshelper_ld_unsaved";

    /** Main inventory (36) followed by the offhand. */
    private static final int ITEM_SLOTS = 37;
    static final int MAIN_SLOTS = 36;
    static final int ARMOR_SLOTS = 4;

    private final NonNullList<ItemStack> playerItems;
    private final NonNullList<ItemStack> playerArmor;

    // Stacks whose item no longer exists (a removed mod): shown as empty, but written back verbatim so the
    // log keeps them should the mod return.
    private final Map<Integer, CompoundTag> unreadableItems;
    private final Map<Integer, CompoundTag> unreadableArmor;

    private InventoryProperty(NonNullList<ItemStack> playerItems, NonNullList<ItemStack> playerArmor,
                              Map<Integer, CompoundTag> unreadableItems, Map<Integer, CompoundTag> unreadableArmor) {
        this.playerItems = padded(playerItems, ITEM_SLOTS);
        this.playerArmor = padded(playerArmor, ARMOR_SLOTS);
        this.unreadableItems = unreadableItems;
        this.unreadableArmor = unreadableArmor;
    }

    public InventoryProperty(Inventory playerInventory) {
        this.playerItems = NonNullList.withSize(ITEM_SLOTS, ItemStack.EMPTY);
        this.playerArmor = NonNullList.withSize(ARMOR_SLOTS, ItemStack.EMPTY);
        this.unreadableItems = Map.of();
        this.unreadableArmor = Map.of();

        copy(playerInventory.armor, playerArmor, ARMOR_SLOTS);
        copy(playerInventory.items, playerItems, 36);

        playerItems.set(36, playerInventory.offhand.get(0).copy());
    }

    @Override
    public DeathInfoPropertyType<?> getType() {
        return Type.INSTANCE;
    }

    @Override
    public Component formatted() {
        return Component.empty();
    }

    @Override
    public String toSearchableString() {
        StringBuilder builder = new StringBuilder();

        playerItems.forEach(stack -> {
            if (!stack.isEmpty()) builder.append(stack.getHoverName().getString()).append(' ');
        });
        playerArmor.forEach(stack -> {
            if (!stack.isEmpty()) builder.append(stack.getHoverName().getString()).append(' ');
        });

        return builder.toString();
    }

    @Override
    public int restore(ServerPlayer player) {
        restoreInto(player.getInventory());
        return 0;
    }

    /** Into their own places where those are empty, the rest wherever there is one. */
    @Override
    public int add(ServerPlayer player, StackPool kept) {
        return ExtraItemsProperty.give(player, addInto(player.getInventory(), kept));
    }

    /** Fills empty places; returns the stacks whose place is taken. */
    List<ItemStack> addInto(Inventory inventory, StackPool kept) {
        var left = new ArrayList<ItemStack>();
        fill(playerArmor, inventory.armor, ARMOR_SLOTS, kept, left);
        fill(playerItems, inventory.items, MAIN_SLOTS, kept, left);
        fill(playerItems.subList(MAIN_SLOTS, ITEM_SLOTS), inventory.offhand, 1, kept, left);
        inventory.setChanged();
        return left;
    }

    private static void fill(List<ItemStack> from, NonNullList<ItemStack> to, int places, StackPool kept, List<ItemStack> left) {
        for (int i = 0; i < places; i++) {
            var stack = kept.without(from.get(i));
            if (stack.isEmpty()) continue;
            if (i < to.size() && to.get(i).isEmpty()) to.set(i, stack);
            else left.add(stack);
        }
    }

    /** Replaces everything the inventory holds, places other mods add included. */
    void restoreInto(Inventory inventory) {
        inventory.clearContent();

        copy(playerArmor, inventory.armor, Math.min(ARMOR_SLOTS, inventory.armor.size()));
        copy(playerItems, inventory.items, Math.min(36, inventory.items.size()));

        // copied like the rest: the restored stack must never be the logged instance
        inventory.offhand.set(0, playerItems.get(36).copy());
        inventory.setChanged();
    }

    public NonNullList<ItemStack> getPlayerArmor() {
        return playerArmor;
    }

    public NonNullList<ItemStack> getPlayerItems() {
        return playerItems;
    }

    private static void copy(NonNullList<ItemStack> from, NonNullList<ItemStack> to, int maxItems) {
        for (int i = 0; i < maxItems && i < from.size() && i < to.size(); i++) to.set(i, from.get(i).copy());
    }

    private static NonNullList<ItemStack> padded(NonNullList<ItemStack> list, int size) {
        if (list.size() >= size) return list;
        var padded = NonNullList.withSize(size, ItemStack.EMPTY);
        for (int i = 0; i < list.size(); i++) padded.set(i, list.get(i));
        return padded;
    }

    static ListTag encodeStacks(NonNullList<ItemStack> stacks, Map<Integer, CompoundTag> unreadable, HolderLookup.Provider registries) {
        var list = new ListTag();
        for (int i = 0; i < stacks.size(); i++) {
            var raw = unreadable.get(i);
            if (raw != null) {
                list.add(raw.copy());
                continue;
            }
            // an empty stack is an empty compound; one stack that cannot be saved (a mod's component rejecting
            // its own value, a count beyond what the codec allows) costs only its slot, not the inventory
            try {
                list.add(stacks.get(i).saveOptional(registries));
            } catch (RuntimeException e) {
                DeathsHelperLd.LOGGER.error("Could not save logged item {}; its slot keeps only the item id and count", stacks.get(i), e);
                list.add(unsavedPlaceholder(stacks.get(i)));
            }
        }
        return list;
    }

    static NonNullList<ItemStack> decodeStacks(ListTag list, Map<Integer, CompoundTag> unreadable, HolderLookup.Provider registries) {
        var ops = registries.createSerializationContext(NbtOps.INSTANCE);
        var stacks = NonNullList.<ItemStack>create();
        for (int i = 0; i < list.size(); i++) {
            var tag = list.getCompound(i);
            if (tag.isEmpty()) {
                stacks.add(ItemStack.EMPTY);
                continue;
            }

            // not ItemStack.parse: that logs an error per stack, and a pack that dropped a mod has hundreds
            var stack = ItemStack.CODEC.parse(ops, tag).result();
            if (stack.isEmpty()) unreadable.put(i, tag);
            stacks.add(stack.orElse(ItemStack.EMPTY));
        }
        return stacks;
    }

    private static CompoundTag unsavedPlaceholder(ItemStack stack) {
        var what = new CompoundTag();
        what.putString("id", net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
        what.putInt("count", stack.getCount());
        var tag = new CompoundTag();
        tag.put(UNSAVED_TAG, what);
        return tag;
    }

    /**
     * The stacks among {@code stacks} that cannot be saved (audit L4: a count beyond the codec's 99 from a storage mod,
     * a component rejecting its own value), as "name xcount" for staff. Tried on the calling thread when a death is
     * captured, so the entry can say up front that a restore will be incomplete.
     */
    public static List<String> unsaveable(Iterable<ItemStack> stacks, HolderLookup.Provider registries) {
        var ops = registries.createSerializationContext(NbtOps.INSTANCE);
        var found = new ArrayList<String>();
        for (var stack : stacks) {
            if (stack.isEmpty()) continue;
            boolean saved;
            try {
                saved = ItemStack.CODEC.encodeStart(ops, stack).result().isPresent();
            } catch (RuntimeException e) {
                saved = false;
            }
            if (!saved) found.add(stack.getHoverName().getString() + " x" + stack.getCount());
        }
        return found;
    }

    /** Every stack of the logged inventory, armor included. */
    public List<ItemStack> allStacks() {
        var all = new ArrayList<ItemStack>(playerItems);
        all.addAll(playerArmor);
        return all;
    }

    /** Logged stacks whose item or components don't exist in this game (a removed mod); kept in the file as is. */
    public int unreadableItemCount() {
        return unreadableItems.size() + unreadableArmor.size();
    }

    public static class Type extends DeathInfoPropertyType<InventoryProperty> {

        public static final Type INSTANCE = new Type();

        private Type() {
            super("deathshelper_ld.property.inventory", DeathsHelperLd.id("inventory"));
        }

        @Override
        public boolean displayedInInfoView() {
            return false;
        }

        @Override
        public boolean includedInSummary() {
            return false;
        }

        @Override
        public CompoundTag encode(InventoryProperty property, HolderLookup.Provider registries) {
            var tag = new CompoundTag();
            tag.put("items", encodeStacks(property.playerItems, property.unreadableItems, registries));
            tag.put("armor", encodeStacks(property.playerArmor, property.unreadableArmor, registries));
            return tag;
        }

        @Override
        public InventoryProperty decode(CompoundTag tag, HolderLookup.Provider registries) {
            var unreadableItems = new HashMap<Integer, CompoundTag>();
            var unreadableArmor = new HashMap<Integer, CompoundTag>();
            return new InventoryProperty(
                    decodeStacks(tag.getList("items", Tag.TAG_COMPOUND), unreadableItems, registries),
                    decodeStacks(tag.getList("armor", Tag.TAG_COMPOUND), unreadableArmor, registries),
                    unreadableItems, unreadableArmor
            );
        }
    }
}
