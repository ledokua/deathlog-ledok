package net.ledok.deathshelperld.server;

import net.ledok.deathshelperld.death_info.DeathInfo;
import net.ledok.deathshelperld.death_info.ItemListProperty;
import net.ledok.deathshelperld.death_info.StackPool;
import net.minecraft.core.HolderLookup;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * What a grave holds beyond the death's log entry. A restore empties the grave, so anything the entry lacks would be gone:
 * stacks from places the version that logged it didn't record (before 1.0.6), accessory slots of other mods, stacks
 * that could not be saved.
 */
final class GraveContents {

    private GraveContents() {}

    /** Every stack restoring {@code info} gives back; pass a copy made by {@link DeathInfo#copy}, which is what gets restored. */
    static List<ItemStack> returnedBy(DeathInfo info) {
        var stacks = new ArrayList<ItemStack>(info.getPlayerItems());
        stacks.addAll(info.getPlayerArmor());
        for (var property : info.properties().values()) {
            if (property instanceof ItemListProperty items) stacks.addAll(items.displayedItems());
        }
        return stacks;
    }

    /** The items in {@code grave} that are not in {@code returned}, by item, data and amount, in ordinary stack sizes. */
    static List<ItemStack> missing(List<ItemStack> grave, List<ItemStack> returned, HolderLookup.Provider registries) {
        var available = new StackPool(returned);
        var missing = new ArrayList<ItemStack>();
        for (var held : grave) {
            var stack = StackPool.asSaved(held, registries);
            int left = available.take(stack);
            while (left > 0) {
                int part = Math.min(left, stack.getMaxStackSize());
                missing.add(stack.copyWithCount(part));
                left -= part;
            }
        }
        return missing;
    }
}
