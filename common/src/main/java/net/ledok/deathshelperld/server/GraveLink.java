package net.ledok.deathshelperld.server;

import net.ledok.deathshelperld.DeathsHelperLd;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Method;
import java.util.UUID;

/**
 * Soft link to Graves_LD's {@code GraveRestoreApi} (Fabric mod id {@code yigd}, 1.0.3+): the grave made for a logged
 * death, so a restore can empty it instead of handing out a second copy of its items (audit H1). Reflection, not a
 * compile dependency: without Graves_LD, or with a version that lacks the API, every lookup answers
 * {@link State#UNAVAILABLE} and restores behave as before. Server thread only.
 */
public final class GraveLink {

    static final String API_CLASS = "com.b1n_ry.yigd.api.GraveRestoreApi";

    public enum State {
        /** Graves_LD (or its API) is not installed: nothing is known about a grave. */
        UNAVAILABLE,
        /** No grave was made for this death (or it can't be matched, e.g. entries logged before game time was stored). */
        NONE,
        /** The grave still holds the items. */
        UNCLAIMED,
        /** The player (or someone) already took the items. */
        CLAIMED,
        /** The grave is gone without being claimed (destroyed, expired, emptied by an earlier restore). */
        DESTROYED
    }

    /** @param gravePos where the grave stands (it may differ from the death position); null if unknown */
    public record Match(State state, @Nullable UUID graveId, @Nullable BlockPos gravePos) {
        static final Match UNAVAILABLE = new Match(State.UNAVAILABLE, null, null);
    }

    private static String apiClass = API_CLASS;
    private static boolean resolved;
    private static @Nullable Method find;
    private static @Nullable Method consume;
    private static @Nullable Method matchState;
    private static @Nullable Method matchGraveId;
    private static @Nullable Method matchGravePos;

    private GraveLink() {}

    /** Tests point the link at a stand-in API. */
    static synchronized void useApi(String className) {
        apiClass = className;
        resolved = false;
        find = null;
    }

    private static synchronized boolean available() {
        if (!resolved) {
            resolved = true;
            try {
                var api = Class.forName(apiClass);
                find = api.getMethod("find", MinecraftServer.class, UUID.class, ResourceKey.class, BlockPos.class, long.class);
                consume = api.getMethod("consumeForRestore", MinecraftServer.class, UUID.class, String.class);
                matchState = find.getReturnType().getMethod("state");
                matchGraveId = find.getReturnType().getMethod("graveId");
                try {
                    matchGravePos = find.getReturnType().getMethod("gravePos");
                } catch (NoSuchMethodException e) {
                    matchGravePos = null; // optional: only used in the message to staff
                }
                DeathsHelperLd.LOGGER.info("Graves_LD found: restores empty the matching grave");
            } catch (ClassNotFoundException e) {
                find = null;
            } catch (ReflectiveOperationException | RuntimeException e) {
                find = null;
                DeathsHelperLd.LOGGER.warn("Graves_LD is installed but its restore API does not match ({}); restores ignore graves", e.toString());
            }
        }
        return find != null;
    }

    /** @param gameTime the world's game time at the death, or -1 when the entry has none */
    public static Match find(MinecraftServer server, UUID owner, ResourceKey<Level> dimension, BlockPos deathPos, long gameTime) {
        if (!available()) return Match.UNAVAILABLE;
        try {
            Object match = find.invoke(null, server, owner, dimension, deathPos, gameTime);
            if (match == null) return new Match(State.NONE, null, null);
            var state = State.valueOf(((Enum<?>) matchState.invoke(match)).name());
            var gravePos = matchGravePos == null ? null : (BlockPos) matchGravePos.invoke(match);
            return new Match(state, (UUID) matchGraveId.invoke(match), gravePos);
        } catch (ReflectiveOperationException | RuntimeException e) {
            DeathsHelperLd.LOGGER.error("Graves_LD grave lookup failed", e);
            return Match.UNAVAILABLE;
        }
    }

    /** Empties an unclaimed grave without dropping anything; false if it was not (still) unclaimed or the call failed. */
    public static boolean consumeForRestore(MinecraftServer server, UUID graveId, String staffName) {
        if (!available()) return false;
        try {
            return Boolean.TRUE.equals(consume.invoke(null, server, graveId, staffName));
        } catch (ReflectiveOperationException | RuntimeException e) {
            DeathsHelperLd.LOGGER.error("Graves_LD could not empty grave {}", graveId, e);
            return false;
        }
    }
}
