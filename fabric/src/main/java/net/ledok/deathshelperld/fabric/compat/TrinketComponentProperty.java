package net.ledok.deathshelperld.fabric.compat;

import net.ledok.deathshelperld.DeathsHelperLd;
import net.ledok.deathshelperld.DeathsHelperText;
import net.ledok.deathshelperld.death_info.DeathInfo;
import net.ledok.deathshelperld.death_info.DeathInfoPropertyType;
import net.ledok.deathshelperld.death_info.ItemListProperty;
import net.ledok.deathshelperld.death_info.RestorableDeathInfoProperty;
import net.ledok.deathshelperld.death_info.StackPool;
import net.ledok.deathshelperld.death_info.properties.ExtraItemsProperty;
import dev.emi.trinkets.api.TrinketComponent;
import dev.emi.trinkets.api.TrinketsApi;
import net.minecraft.ChatFormatting;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The player's Trinkets slots, kept as the component's own NBT ({@code {<group>: {<slot>: {Items: [...],
 * Metadata: {...}}}}}) so restoring is a plain read-back.
 */
public class TrinketComponentProperty implements RestorableDeathInfoProperty, ItemListProperty {

    public static final String KEY = "trinkets";

    private final CompoundTag componentNbt;
    private final List<ItemStack> trinkets;

    private TrinketComponentProperty(CompoundTag componentNbt, HolderLookup.Provider registries) {
        this.componentNbt = componentNbt;
        this.trinkets = readItems(componentNbt, registries);
    }

    private static List<ItemStack> readItems(CompoundTag componentNbt, HolderLookup.Provider registries) {
        var ops = registries.createSerializationContext(NbtOps.INSTANCE);
        var items = new ArrayList<ItemStack>();
        for (var groupKey : componentNbt.getAllKeys()) {
            var group = componentNbt.getCompound(groupKey);
            for (var slotKey : group.getAllKeys()) {
                var list = group.getCompound(slotKey).getList("Items", Tag.TAG_COMPOUND);
                for (int i = 0; i < list.size(); i++) {
                    // skips stacks of absent mods without logging each; the raw component data keeps them
                    ItemStack.CODEC.parse(ops, list.getCompound(i)).result().ifPresent(items::add);
                }
            }
        }
        return items;
    }

    @Override
    public DeathInfoPropertyType<?> getType() {
        return Type.INSTANCE;
    }

    @Override
    public Component formatted() {
        return DeathsHelperText.translatable("deathshelper_ld.property.trinkets.value",
                Component.literal(String.valueOf(trinkets.size())).withStyle(ChatFormatting.AQUA));
    }

    @Override
    public String toSearchableString() {
        StringBuilder builder = new StringBuilder();
        trinkets.forEach(stack -> builder.append(stack.getHoverName().getString()).append(' '));
        return builder.toString();
    }

    @Override
    public List<ItemStack> displayedItems() {
        return trinkets;
    }

    @Override
    public int restore(ServerPlayer player) {
        TrinketsApi.getTrinketComponent(player).ifPresent(component -> {
            component.readFromNbt(this.componentNbt.copy(), player.registryAccess());
            TrinketsApi.TRINKET_COMPONENT.sync(player);
        });
        return 0;
    }

    /** Into their own slots where those exist and are empty, the rest into the inventory. */
    @Override
    public int add(ServerPlayer player, StackPool kept) {
        var ops = player.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        var left = new ArrayList<ItemStack>();
        var inventory = TrinketsApi.getTrinketComponent(player).map(TrinketComponent::getInventory).orElse(Map.of());
        for (var groupKey : componentNbt.getAllKeys()) {
            var group = componentNbt.getCompound(groupKey);
            for (var slotKey : group.getAllKeys()) {
                var slots = inventory.getOrDefault(groupKey, Map.of()).get(slotKey);
                var list = group.getCompound(slotKey).getList("Items", Tag.TAG_COMPOUND);
                for (int i = 0; i < list.size(); i++) {
                    var stack = kept.without(ItemStack.CODEC.parse(ops, list.getCompound(i)).result().orElse(ItemStack.EMPTY));
                    if (stack.isEmpty()) continue;
                    if (slots != null && i < slots.getContainerSize() && slots.getItem(i).isEmpty()) slots.setItem(i, stack);
                    else left.add(stack);
                }
            }
        }
        TrinketsApi.TRINKET_COMPONENT.sync(player);
        return ExtraItemsProperty.give(player, left);
    }

    public static void apply(DeathInfo info, Player player) {
        TrinketsApi.getTrinketComponent(player).ifPresent(component -> {
            var nbt = new CompoundTag();
            component.writeToNbt(nbt, player.registryAccess());
            info.setProperty(KEY, new TrinketComponentProperty(nbt, player.registryAccess()));
        });
    }

    public static class Type extends DeathInfoPropertyType<TrinketComponentProperty> {

        public static final Type INSTANCE = new Type();

        private Type() {
            super("deathshelper_ld.property.trinkets", DeathsHelperLd.id("trinkets"));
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
        public CompoundTag encode(TrinketComponentProperty property, HolderLookup.Provider registries) {
            var tag = new CompoundTag();
            tag.put("component", property.componentNbt.copy());
            return tag;
        }

        @Override
        public TrinketComponentProperty decode(CompoundTag tag, HolderLookup.Provider registries) {
            if (!tag.contains("component", Tag.TAG_COMPOUND)) throw new IllegalArgumentException("no Trinkets component data");
            return new TrinketComponentProperty(tag.getCompound("component"), registries);
        }
    }
}
