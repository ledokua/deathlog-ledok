package net.ledok.deathshelperld.death_info;

import net.minecraft.server.level.ServerPlayer;

public interface RestorableDeathInfoProperty extends DeathInfoProperty {

    /**
     * Gives the player what this property recorded, replacing what they have there now.
     *
     * @return how many stacks had no place and were dropped at the player instead
     */
    int restore(ServerPlayer player);

}
