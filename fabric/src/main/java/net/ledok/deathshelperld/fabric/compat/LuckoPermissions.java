package net.ledok.deathshelperld.fabric.compat;

import me.lucko.fabric.api.permissions.v0.Permissions;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerPlayer;

/** fabric-permissions-api (LuckPerms & co.); only touched when that mod is loaded. */
public final class LuckoPermissions {
    private LuckoPermissions() {}

    public static boolean check(ServerPlayer player, String node, int defaultLevel) {
        return Permissions.check(player, node, defaultLevel);
    }

    public static boolean check(CommandSourceStack source, String node, int defaultLevel) {
        return Permissions.check(source, node, defaultLevel);
    }
}
