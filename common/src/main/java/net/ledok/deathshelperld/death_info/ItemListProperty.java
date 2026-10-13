package net.ledok.deathshelperld.death_info;

import net.minecraft.world.item.ItemStack;

import java.util.List;

/**
 * A property holding items beyond the vanilla inventory (Trinkets, Curios, ...). The info view shows them as
 * an extra row of slots under the inventory, titled with the property's name.
 */
public interface ItemListProperty extends DeathInfoProperty {

    /** The non-empty stacks to show; never mutated by the caller. */
    List<ItemStack> displayedItems();
}
