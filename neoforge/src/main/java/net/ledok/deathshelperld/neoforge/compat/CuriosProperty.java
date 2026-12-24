package net.ledok.deathshelperld.neoforge.compat;

import net.ledok.deathshelperld.DeathsHelperLd;
import net.ledok.deathshelperld.DeathsHelperText;
import net.ledok.deathshelperld.death_info.DeathInfo;
import net.ledok.deathshelperld.death_info.DeathInfoPropertyType;
import net.ledok.deathshelperld.death_info.ItemListProperty;
import net.ledok.deathshelperld.death_info.RestorableDeathInfoProperty;
import net.ledok.deathshelperld.death_info.StackPool;
import net.ledok.deathshelperld.death_info.properties.ExtraItemsProperty;
import net.minecraft.ChatFormatting;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import top.theillusivec4.curios.api.CuriosApi;

import java.util.ArrayList;
import java.util.List;

/**
 * The player's Curios slots (stacks and cosmetics), in the layout of Curios' own
 * {@code saveInventory}/{@code loadInventory} pair: {@code [{Identifier, Stacks: {Items: [...]}, Cosmetics: {...}}]}.
 */
public class CuriosProperty implements RestorableDeathInfoProperty, ItemListProperty {

    public static final String KEY = "curios";

    private final ListTag inventory;
    private final List<ItemStack> items;

    private CuriosProperty(ListTag inventory, HolderLookup.Provider registries) {
        this.inventory = inventory;
        this.items = readItems(inventory, registries);
    }

    private static List<ItemStack> readItems(ListTag inventory, HolderLookup.Provider registries) {
        var ops = registries.createSerializationContext(NbtOps.INSTANCE);
        var items = new ArrayList<ItemStack>();
        for (int i = 0; i < inventory.size(); i++) {
            var slotType = inventory.getCompound(i);
            for (var handler : List.of("Stacks", "Cosmetics")) {
                var list = slotType.getCompound(handler).getList("Items", Tag.TAG_COMPOUND);
                for (int j = 0; j < list.size(); j++) {
                    ItemStack.CODEC.parse(ops, list.getCompound(j)).result().ifPresent(items::add);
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
        return DeathsHelperText.translatable("deathshelper_ld.property.curios.value",
                Component.literal(String.valueOf(items.size())).withStyle(ChatFormatting.AQUA));
    }

    @Override
    public String toSearchableString() {
        StringBuilder builder = new StringBuilder();
        items.forEach(stack -> builder.append(stack.getHoverName().getString()).append(' '));
        return builder.toString();
    }

    @Override
    public List<ItemStack> displayedItems() {
        return items;
    }

    @Override
    public int restore(ServerPlayer player) {
        CuriosApi.getCuriosInventory(player).ifPresent(handler -> {
            // Curios only refills slots the player still has; stacks of slot types that are gone (or slots beyond
            // the current count) would vanish, so they go to the inventory instead
            var orphans = new ArrayList<ItemStack>();
            var ops = player.registryAccess().createSerializationContext(NbtOps.INSTANCE);
            for (int i = 0; i < inventory.size(); i++) {
                var slotType = inventory.getCompound(i);
                int slots = handler.getStacksHandler(slotType.getString("Identifier")).map(stacks -> stacks.getSlots()).orElse(0);
                for (var part : List.of("Stacks", "Cosmetics")) {
                    var list = slotType.getCompound(part).getList("Items", Tag.TAG_COMPOUND);
                    for (int j = 0; j < list.size(); j++) {
                        var tag = list.getCompound(j);
                        if (tag.getInt("Slot") < slots) continue;
                        ItemStack.CODEC.parse(ops, tag).result().ifPresent(orphans::add);
                    }
                }
            }

            handler.saveInventory(true); // clears what is equipped now, like the inventory restore does
            handler.loadInventory(inventory.copy());
            orphans.forEach(stack -> player.getInventory().placeItemBackInInventory(stack));
        });
        return 0;
    }

    /** Into their own slots where those exist and are empty, the rest into the inventory. */
    @Override
    public int add(ServerPlayer player, StackPool kept) {
        var ops = player.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        var left = new ArrayList<ItemStack>();
        var handler = CuriosApi.getCuriosInventory(player);
        for (int i = 0; i < inventory.size(); i++) {
            var slotType = inventory.getCompound(i);
            var slots = handler.flatMap(curios -> curios.getStacksHandler(slotType.getString("Identifier")));
            for (var part : List.of("Stacks", "Cosmetics")) {
                var places = slots.map(stacks -> part.equals("Stacks") ? stacks.getStacks() : stacks.getCosmeticStacks()).orElse(null);
                var list = slotType.getCompound(part).getList("Items", Tag.TAG_COMPOUND);
                for (int j = 0; j < list.size(); j++) {
                    var tag = list.getCompound(j);
                    var stack = kept.without(ItemStack.CODEC.parse(ops, tag).result().orElse(ItemStack.EMPTY));
                    if (stack.isEmpty()) continue;
                    int slot = tag.getInt("Slot");
                    if (places != null && slot < places.getSlots() && places.getStackInSlot(slot).isEmpty()) places.setStackInSlot(slot, stack);
                    else left.add(stack);
                }
            }
        }
        return ExtraItemsProperty.give(player, left);
    }

    public static void apply(DeathInfo info, Player player) {
        CuriosApi.getCuriosInventory(player).ifPresent(handler ->
                info.setProperty(KEY, new CuriosProperty(handler.saveInventory(false), player.registryAccess())));
    }

    public static class Type extends DeathInfoPropertyType<CuriosProperty> {

        public static final Type INSTANCE = new Type();

        private Type() {
            super("deathshelper_ld.property.curios", DeathsHelperLd.id("curios"));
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
        public CompoundTag encode(CuriosProperty property, HolderLookup.Provider registries) {
            var tag = new CompoundTag();
            tag.put("inventory", property.inventory.copy());
            return tag;
        }

        @Override
        public CuriosProperty decode(CompoundTag tag, HolderLookup.Provider registries) {
            if (!tag.contains("inventory", Tag.TAG_LIST)) throw new IllegalArgumentException("no Curios inventory data");
            return new CuriosProperty(tag.getList("inventory", Tag.TAG_COMPOUND), registries);
        }
    }
}
