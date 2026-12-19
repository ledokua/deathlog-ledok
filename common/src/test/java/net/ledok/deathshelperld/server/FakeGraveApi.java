package net.ledok.deathshelperld.server;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;

import java.util.UUID;

/** Stands in for Graves_LD's GraveRestoreApi, with the shape GraveLink expects. */
public final class FakeGraveApi {
    public enum State { NONE, UNCLAIMED, CLAIMED, DESTROYED }
    public record Match(State state, UUID graveId, BlockPos gravePos) {}

    static Match next;
    static boolean consumeResult;
    static long lastGameTime;
    static String lastStaff;

    public static Match find(MinecraftServer server, UUID owner, ResourceKey<Level> dim, BlockPos deathPos, long gameTime) {
        lastGameTime = gameTime;
        return next;
    }

    public static boolean consumeForRestore(MinecraftServer server, UUID graveId, String staffName) {
        lastStaff = staffName;
        return consumeResult;
    }
}
