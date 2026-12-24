package net.ledok.deathshelperld.server;

import net.ledok.deathshelperld.DeathsHelperLd;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Soft link to Graves_LD's {@code GraveRestoreApi} (Fabric mod id {@code yigd}, 1.0.3+): the grave made for a logged
 * death, so a restore can empty it instead of handing out a second copy of its items (audit H1). Reflection, not a
 * compile dependency: without Graves_LD, or with a version that lacks the API, every lookup answers
 * {@link State#UNAVAILABLE} and restores behave as before. Server thread only.
 */
public final class GraveLink {

    static final String API_CLASS = "com.b1n_ry.yigd.api.GraveRestoreApi";
    /** Not part of the API: only read, to see what a grave holds ({@link #contents}). */
    static final String GRAVES_CLASS = "com.b1n_ry.yigd.data.DeathInfoManager";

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
    private static String gravesClass = GRAVES_CLASS;
    private static boolean resolved;
    private static @Nullable Method find;
    private static @Nullable Method consume;
    private static @Nullable Method matchState;
    private static @Nullable Method matchGraveId;
    private static @Nullable Method matchGravePos;

    private GraveLink() {}

    /** Tests point the link at a stand-in API. */
    static synchronized void useApi(String className) {
        useApi(className, GRAVES_CLASS);
    }

    static synchronized void useApi(String className, String gravesClassName) {
        apiClass = className;
        gravesClass = gravesClassName;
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

    /**
     * Copies of all stacks a grave would give its owner: the player inventory and other mods' slots, without those that
     * were kept, dropped or destroyed at the death. Null if they can't be read; the grave must then not be emptied.
     */
    public static @Nullable List<ItemStack> contents(MinecraftServer server, UUID graveId) {
        try {
            // null from the API can also mean "nothing in it": the grave itself tells the two apart
            var fromApi = fromApi("graveItems", server, graveId);
            return fromApi != null ? fromApi : readContents(graveId);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            DeathsHelperLd.LOGGER.error("Could not read the items of Graves_LD grave {}", graveId, e);
            return null;
        }
    }

    /**
     * Copies of the stacks the player kept at the death (soulbound), as they were then. Null if unknown; an emptied grave
     * has forgotten them, so ask before {@link #consumeForRestore}. Always null before Graves_LD 1.0.7: its record held the
     * very stacks the player went on using, so a worn tool would no longer be recognized as the kept one.
     */
    public static @Nullable List<ItemStack> kept(MinecraftServer server, UUID graveId) {
        try {
            return fromApi("keptItems", server, graveId);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            DeathsHelperLd.LOGGER.error("Could not read what was kept at the death of Graves_LD grave {}", graveId, e);
            return null;
        }
    }

    /** What an API method added in Graves_LD 1.0.7 returns; null without that method. */
    private static @Nullable List<ItemStack> fromApi(String name, MinecraftServer server, UUID graveId) throws ReflectiveOperationException {
        java.lang.reflect.Method method;
        try {
            method = Class.forName(apiClass).getMethod(name, MinecraftServer.class, UUID.class);
        } catch (NoSuchMethodException e) {
            return null;
        }
        var stacks = (List<?>) method.invoke(null, server, graveId);
        return stacks == null ? null : copies(stacks);
    }

    private static @Nullable List<ItemStack> readContents(UUID graveId) throws ReflectiveOperationException {
        var manager = Class.forName(gravesClass);
        var grave = (Optional<?>) manager.getMethod("getGrave", UUID.class).invoke(manager.getField("INSTANCE").get(null), graveId);
        if (grave.isEmpty()) return null;
        Object inventory = call(grave.get(), "getInventoryComponent");
        Predicate<Object> inGrave = rule -> ((Enum<?>) rule).name().equals("PUT_IN_GRAVE");
        Object part = inventory.getClass().getMethod("filteredInv", Predicate.class).invoke(inventory, inGrave);
        var stacks = new ArrayList<Object>();
        for (Object item : (List<?>) call(part, "getItems")) stacks.add(item.getClass().getField("stack").get(item));
        stacks.addAll((List<?>) part.getClass().getMethod("getAllExtraItems", boolean.class).invoke(part, true));
        return copies(stacks);
    }

    private static List<ItemStack> copies(List<?> stacks) {
        return stacks.stream().map(ItemStack.class::cast).filter(stack -> !stack.isEmpty()).map(ItemStack::copy).toList();
    }

    private static Object call(Object on, String method) throws ReflectiveOperationException {
        return on.getClass().getMethod(method).invoke(on);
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
