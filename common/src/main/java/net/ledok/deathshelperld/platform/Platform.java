package net.ledok.deathshelperld.platform;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerPlayer;

import java.nio.file.Path;
import java.util.ServiceLoader;

/** Loader-specific odds and ends; each loader module provides one implementation via ServiceLoader. */
public interface Platform {
    Platform INSTANCE = ServiceLoader.load(Platform.class).findFirst()
            .orElseThrow(() -> new IllegalStateException("No DeathsHelper_LD Platform service"));

    /** The game (instance / server) directory. */
    Path gameDir();

    /** The game's {@code config/} directory. */
    Path configDir();

    boolean isModLoaded(String modId);

    /** True on a dedicated server, false on the physical client (including its integrated server). */
    boolean isDedicatedServer();

    /**
     * Permission check for one of the mod's nodes ({@code deathshelper_ld.list}, {@code .view}, {@code .restore},
     * {@code .delete}): the loader's permission system when one is available (fabric-permissions-api /
     * NeoForge's PermissionAPI), otherwise the vanilla operator level.
     */
    boolean hasPermission(ServerPlayer player, String node, int defaultLevel);

    /** As {@link #hasPermission(ServerPlayer, String, int)}, for command sources (console, command blocks). */
    boolean hasPermission(CommandSourceStack source, String node, int defaultLevel);
}
