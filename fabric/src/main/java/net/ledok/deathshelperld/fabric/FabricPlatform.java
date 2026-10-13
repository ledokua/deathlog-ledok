package net.ledok.deathshelperld.fabric;

import net.ledok.deathshelperld.fabric.compat.LuckoPermissions;
import net.ledok.deathshelperld.platform.Platform;
import net.fabricmc.api.EnvType;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerPlayer;

import java.nio.file.Path;

public final class FabricPlatform implements Platform {

    private final boolean permissionsApi = FabricLoader.getInstance().isModLoaded("fabric-permissions-api-v0");

    @Override
    public Path gameDir() {
        return FabricLoader.getInstance().getGameDir();
    }

    @Override
    public Path configDir() {
        return FabricLoader.getInstance().getConfigDir();
    }

    @Override
    public boolean isModLoaded(String modId) {
        return FabricLoader.getInstance().isModLoaded(modId);
    }

    @Override
    public boolean isDedicatedServer() {
        return FabricLoader.getInstance().getEnvironmentType() == EnvType.SERVER;
    }

    @Override
    public boolean hasPermission(ServerPlayer player, String node, int defaultLevel) {
        return permissionsApi ? LuckoPermissions.check(player, node, defaultLevel) : player.hasPermissions(defaultLevel);
    }

    @Override
    public boolean hasPermission(CommandSourceStack source, String node, int defaultLevel) {
        return permissionsApi ? LuckoPermissions.check(source, node, defaultLevel) : source.hasPermission(defaultLevel);
    }
}
