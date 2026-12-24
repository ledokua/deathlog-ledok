package net.ledok.deathshelperld.death_info.properties;

import net.ledok.deathshelperld.DeathsHelperLd;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Method;

/**
 * Soft link to Inventory_LD (mod id {@code inventory_ld}, 0.2.0+): two more places of the player inventory, for the worn
 * weapons. Without that mod, or for a player who doesn't have them, there are none, and weapons are ordinary extra stacks.
 */
final class WeaponSlots {

    static final String API_CLASS = "net.ledok.inventory_ld.api.InventoryApi";
    static final String PLACES_CLASS = "net.ledok.inventory_ld.core.WeaponSlots";
    private static final int[] NONE = new int[0];

    private static String apiClass = API_CLASS;
    private static String placesClass = PLACES_CLASS;
    private static boolean resolved;
    private static @Nullable Method has;
    private static int[] places = NONE;

    private WeaponSlots() {}

    /** Tests point the link at a stand-in. */
    static synchronized void useApi(String api, String placesIn) {
        apiClass = api;
        placesClass = placesIn;
        resolved = false;
        has = null;
    }

    private static synchronized boolean available() {
        if (!resolved) {
            resolved = true;
            try {
                var method = Class.forName(apiClass).getMethod("weaponSlots", Player.class);
                var numbers = Class.forName(placesClass);
                places = new int[]{numbers.getField("A").getInt(null), numbers.getField("B").getInt(null)};
                has = method;
                DeathsHelperLd.LOGGER.info("Inventory_LD found: restores put weapons back into the weapon slots");
            } catch (ClassNotFoundException | NoSuchMethodException e) {
                has = null; // not installed, or a version without weapon slots
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                has = null;
                DeathsHelperLd.LOGGER.warn("Inventory_LD's weapon slots have changed ({}); restores put weapons into the backpack", e.toString());
            }
        }
        return has != null;
    }

    /** The place numbers of this player's weapon slots, A then B; empty if they have none right now. */
    static int[] of(Player player) {
        if (!available()) return NONE;
        try {
            return Boolean.TRUE.equals(has.invoke(null, player)) ? places.clone() : NONE;
        } catch (ReflectiveOperationException | RuntimeException e) {
            DeathsHelperLd.LOGGER.error("Could not ask Inventory_LD for the weapon slots of {}", player.getName().getString(), e);
            return NONE;
        }
    }
}
