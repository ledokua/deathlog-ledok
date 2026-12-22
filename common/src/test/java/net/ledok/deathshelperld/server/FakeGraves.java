package net.ledok.deathshelperld.server;

import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;

/** Stands in for the parts of Graves_LD (its grave manager, a grave, its inventory) that GraveLink reads contents from. */
public final class FakeGraves {
    public enum Rule { KEEP, PUT_IN_GRAVE }

    public static final class Item {
        public ItemStack stack;
        public Rule rule;

        Item(ItemStack stack, Rule rule) {
            this.stack = stack;
            this.rule = rule;
        }
    }

    public static FakeGraves INSTANCE = new FakeGraves();

    List<Item> items = List.of();
    List<ItemStack> otherSlots = List.of();

    public Optional<FakeGraves> getGrave(UUID id) {
        return Optional.of(this);
    }

    public FakeGraves getInventoryComponent() {
        return this;
    }

    public FakeGraves filteredInv(Predicate<Rule> filter) {
        var filtered = new FakeGraves();
        filtered.items = new ArrayList<>();
        for (var item : items) filtered.items.add(filter.test(item.rule) ? item : new Item(ItemStack.EMPTY, Rule.KEEP));
        filtered.otherSlots = otherSlots;
        return filtered;
    }

    public List<Item> getItems() {
        return items;
    }

    public List<ItemStack> getAllExtraItems(boolean withoutEmpty) {
        return otherSlots;
    }
}
