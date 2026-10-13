package net.ledok.deathshelperld.neoforge;

import net.ledok.deathshelperld.platform.Platform;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.server.permission.PermissionAPI;

import java.nio.file.Path;

public final class NeoForgePlatform implements Platform {
    @Override
    public Path gameDir() {
        return FMLPaths.GAMEDIR.get();
    }

    @Override
    public Path configDir() {
        return FMLPaths.CONFIGDIR.get();
    }

    @Override
    public boolean isModLoaded(String modId) {
        return ModList.get().isLoaded(modId);
    }

    @Override
    public boolean isDedicatedServer() {
        return FMLEnvironment.dist.isDedicatedServer();
    }

    @Override
    public boolean hasPermission(ServerPlayer player, String node, int defaultLevel) {
        var permissionNode = NeoForgePermissions.NODES.get(node);
        return permissionNode != null ? PermissionAPI.getPermission(player, permissionNode) : player.hasPermissions(defaultLevel);
    }

    @Override
    public boolean hasPermission(CommandSourceStack source, String node, int defaultLevel) {
        // the console and command blocks have no player to ask the permission handler about
        return source.getEntity() instanceof ServerPlayer player ? hasPermission(player, node, defaultLevel) : source.hasPermission(defaultLevel);
    }
}
