package net.ledok.deathshelperld.server;

import net.ledok.deathshelperld.DeathsHelperLd;
import net.ledok.deathshelperld.death_info.DeathInfo;
import net.ledok.deathshelperld.death_info.ItemListProperty;
import net.minecraft.core.HolderLookup;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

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
        var available = new HashMap<Integer, List<ItemStack>>();
        for (var stack : returned) {
            if (!stack.isEmpty()) available.computeIfAbsent(ItemStack.hashItemAndComponents(stack), hash -> new ArrayList<>()).add(stack.copy());
        }

        var missing = new ArrayList<ItemStack>();
        for (var held : grave) {
            var stack = asSaved(held, registries);
            int left = stack.getCount();
            for (var same : available.getOrDefault(ItemStack.hashItemAndComponents(stack), List.of())) {
                if (left == 0) break;
                if (same.isEmpty() || !ItemStack.isSameItemSameComponents(same, stack)) continue;
                int matched = Math.min(left, same.getCount());
                same.shrink(matched);
                left -= matched;
            }
            while (left > 0) {
                int part = Math.min(left, stack.getMaxStackSize());
                missing.add(stack.copyWithCount(part));
                left -= part;
            }
        }
        return missing;
    }

    /** As the log would read it, so data that is never saved doesn't make a logged stack look different. */
    private static ItemStack asSaved(ItemStack stack, HolderLookup.Provider registries) {
        try {
            return ItemStack.parse(registries, stack.copyWithCount(1).save(registries)).map(read -> read.copyWithCount(stack.getCount())).orElse(stack);
        } catch (RuntimeException e) {
            DeathsHelperLd.LOGGER.debug("{} from a grave can't be saved", stack, e);
            return stack;
        }
    }
}
