package com.glisco.deathlog.death_info.properties;

import com.glisco.deathlog.death_info.DeathInfoPropertyType;
import com.glisco.deathlog.death_info.RestorableDeathInfoProperty;
import io.wispforest.endec.Endec;
import io.wispforest.endec.StructEndec;
import io.wispforest.endec.impl.StructEndecBuilder;
import io.wispforest.owo.serialization.endec.MinecraftEndecs;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.core.NonNullList;

import java.util.List;

public class InventoryProperty implements RestorableDeathInfoProperty {

    private static final StructEndec<InventoryProperty> ENDEC = StructEndecBuilder.of(
            defaulted(MinecraftEndecs.ITEM_STACK.listOf()).fieldOf("items", s -> s.playerItems),
            defaulted(MinecraftEndecs.ITEM_STACK.listOf()).fieldOf("armor", s -> s.playerArmor),
            InventoryProperty::new
    );

    private final NonNullList<ItemStack> playerItems;
    private final NonNullList<ItemStack> playerArmor;

    public InventoryProperty(NonNullList<ItemStack> playerItems, NonNullList<ItemStack> playerArmor) {
        this.playerItems = playerItems;
        this.playerArmor = playerArmor;
    }

    // as of 1.21.9 the inventory no longer exposes separate main/armor/offhand
    // lists - the 36 storage slots live in one list and everything worn is
    // addressed through equipment slots. the on-disk layout is kept as it was
    private static final EquipmentSlot[] ARMOR_SLOTS = {
            EquipmentSlot.FEET, EquipmentSlot.LEGS, EquipmentSlot.CHEST, EquipmentSlot.HEAD
    };

    public InventoryProperty(Inventory playerInventory) {
        this.playerItems = NonNullList.withSize(37, ItemStack.EMPTY);
        this.playerArmor = NonNullList.withSize(4, ItemStack.EMPTY);

        final var player = playerInventory.player;

        copy(playerInventory.getNonEquipmentItems(), playerItems, 36);

        for (int i = 0; i < ARMOR_SLOTS.length; i++) {
            playerArmor.set(i, player.getItemBySlot(ARMOR_SLOTS[i]).copy());
        }

        playerItems.set(36, player.getItemBySlot(EquipmentSlot.OFFHAND).copy());
    }

    @Override
    public DeathInfoPropertyType<?> getType() {
        return Type.INSTANCE;
    }

    @Override
    public Component formatted() {
        return null;
    }

    @Override
    public String toSearchableString() {
        StringBuilder builder = new StringBuilder();

        playerItems.forEach(stack -> builder.append(stack.getHoverName().getString()));
        playerArmor.forEach(stack -> builder.append(stack.getHoverName().getString()));

        return builder.toString();
    }

    @Override
    public void restore(ServerPlayer player) {
        final var inventory = player.getInventory();
        inventory.clearContent();

        copy(playerItems, inventory.getNonEquipmentItems(), 36);

        for (int i = 0; i < ARMOR_SLOTS.length; i++) {
            player.setItemSlot(ARMOR_SLOTS[i], playerArmor.get(i).copy());
        }

        player.setItemSlot(EquipmentSlot.OFFHAND, playerItems.get(36).copy());
    }

    public NonNullList<ItemStack> getPlayerArmor() {
        return playerArmor;
    }

    public NonNullList<ItemStack> getPlayerItems() {
        return playerItems;
    }

    private static void copy(NonNullList<ItemStack> list, NonNullList<ItemStack> other) {
        copy(list, other, list.size());
    }

    private static void copy(NonNullList<ItemStack> list, NonNullList<ItemStack> other, int maxItems) {
        for (int i = 0; i < maxItems; i++) other.set(i, list.get(i).copy());
    }

    private static <T> Endec<NonNullList<T>> defaulted(Endec<List<T>> endec) {
        return endec.xmap(ts -> {
                    var defaulted = NonNullList.<T>create();
                    defaulted.addAll(ts);
                    return defaulted;
                },
                defaulted -> defaulted
        );
    }

    public static class Type extends DeathInfoPropertyType<InventoryProperty> {

        public static final Type INSTANCE = new Type();

        private Type() {
            super("deathlog.deathinfoproperty.inventory", Identifier.fromNamespaceAndPath("deathlog", "inventory"));
        }

        @Override
        public boolean displayedInInfoView() {
            return false;
        }

        @Override
        public StructEndec<InventoryProperty> endec() {
            return InventoryProperty.ENDEC;
        }
    }
}
