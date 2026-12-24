package net.ledok.deathshelperld.storage;

import net.ledok.deathshelperld.death_info.DeathInfo;
import net.minecraft.core.RegistryAccess;

import java.util.List;

/** A log the DeathLog screen browses: the player's own (local) or an operator's view of a server log (remote). */
public interface DeathLogStorage {

    /** Oldest first. */
    List<DeathInfo> getDeathInfoList();

    void delete(DeathInfo info);

    /**
     * Restores entry {@code index} of {@link #getDeathInfoList()} onto its player.
     *
     * @param add on top of what they carry now, instead of replacing it (only if {@link #canAdd})
     */
    void restore(int index, boolean add);

    /** False for a server whose version can only replace. */
    boolean canAdd();

    /** The registries entries were decoded with (item tooltips, /give commands). */
    RegistryAccess registries();
}
