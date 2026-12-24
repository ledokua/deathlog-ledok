package net.ledok.deathshelperld.death_info;

import net.ledok.deathshelperld.DeathsHelperLd;
import net.minecraft.core.HolderLookup;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** A number of items to tick off, compared by item and data; how they are split into stacks doesn't matter. */
public final class StackPool {

    private final Map<Integer, List<ItemStack>> stacks = new HashMap<>();

    public StackPool(Iterable<ItemStack> stacks) {
        for (var stack : stacks) {
            if (!stack.isEmpty()) this.stacks.computeIfAbsent(ItemStack.hashItemAndComponents(stack), hash -> new ArrayList<>()).add(stack.copy());
        }
    }

    /** Takes as many of {@code stack}'s items out of the pool as it has; returns how many of them it didn't have. */
    public int take(ItemStack stack) {
        int left = stack.getCount();
        for (var same : stacks.getOrDefault(ItemStack.hashItemAndComponents(stack), List.of())) {
            if (left == 0) break;
            if (same.isEmpty() || !ItemStack.isSameItemSameComponents(same, stack)) continue;
            int matched = Math.min(left, same.getCount());
            same.shrink(matched);
            left -= matched;
        }
        return left;
    }

    /** A copy of {@code stack} without the items the pool had, which are taken out of it. Empty if it had them all. */
    public ItemStack without(ItemStack stack) {
        return stack.isEmpty() ? ItemStack.EMPTY : stack.copyWithCount(take(stack));
    }

    /** The stack as a log would read it, so data that is never saved doesn't make a logged stack look different. */
    public static ItemStack asSaved(ItemStack stack, HolderLookup.Provider registries) {
        try {
            return ItemStack.parse(registries, stack.copyWithCount(1).save(registries)).map(read -> read.copyWithCount(stack.getCount())).orElse(stack);
        } catch (RuntimeException e) {
            DeathsHelperLd.LOGGER.debug("{} can't be saved", stack, e);
            return stack;
        }
    }
}
