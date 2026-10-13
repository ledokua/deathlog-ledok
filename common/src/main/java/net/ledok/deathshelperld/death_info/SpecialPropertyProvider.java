package net.ledok.deathshelperld.death_info;

import net.ledok.deathshelperld.DeathsHelperLd;
import net.minecraft.world.entity.player.Player;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiConsumer;

/** Hooks that add extra properties (Trinkets, Curios, ...) to every death recorded on the running side. */
public final class SpecialPropertyProvider {

    private static final List<BiConsumer<DeathInfo, Player>> applyFunctions = new CopyOnWriteArrayList<>();

    private SpecialPropertyProvider() {}

    public static void register(BiConsumer<DeathInfo, Player> applyFunction) {
        applyFunctions.add(applyFunction);
    }

    public static void apply(DeathInfo info, Player player) {
        for (var function : applyFunctions) {
            try {
                function.accept(info, player);
            } catch (RuntimeException e) {
                // One broken integration must not cost the whole death record.
                DeathsHelperLd.LOGGER.error("A death property provider failed", e);
            }
        }
    }
}
