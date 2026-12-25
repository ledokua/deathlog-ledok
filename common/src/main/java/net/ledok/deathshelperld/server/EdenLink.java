package net.ledok.deathshelperld.server;

import net.ledok.deathshelperld.DeathsHelperLd;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Method;
import java.util.UUID;

/**
 * Soft link to Eden_LD's staff log ({@code EdenModerationApi.audit}, 1.3.170+): who opened whose log, and restored or deleted which death.
 * Reflection, not a compile dependency; without Eden_LD nothing happens. Server thread only.
 */
final class EdenLink {

    static final String API_CLASS = "net.ledok.eden_ld.api.hub.EdenModerationApi";

    private static String apiClass = API_CLASS;
    private static boolean resolved;
    private static @Nullable Method audit;

    private EdenLink() {}

    /** Tests point the link at a stand-in API. */
    static void useApi(String className) {
        apiClass = className;
        resolved = false;
        audit = null;
    }

    /** @param staff who did it, null for the console */
    static void audit(MinecraftServer server, @Nullable ServerPlayer staff, String action, UUID target, String detail) {
        if (!resolved) {
            resolved = true;
            try {
                audit = Class.forName(apiClass).getMethod("audit", String.class, MinecraftServer.class, ServerPlayer.class, String.class, UUID.class, String.class);
                DeathsHelperLd.LOGGER.info("Eden_LD found: views, restores and deletions go into its staff log");
            } catch (ClassNotFoundException e) {
                // not installed
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                DeathsHelperLd.LOGGER.warn("Eden_LD has no staff log this version can write to ({})", e.toString());
            }
        }
        if (audit == null) return;
        try {
            audit.invoke(null, DeathsHelperLd.MOD_ID, server, staff, action, target, detail);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            DeathsHelperLd.LOGGER.error("Could not write '{}' ({}) into Eden_LD's staff log", action, detail, e);
        }
    }
}
