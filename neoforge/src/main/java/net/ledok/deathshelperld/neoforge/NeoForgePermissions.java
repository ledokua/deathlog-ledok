package net.ledok.deathshelperld.neoforge;

import net.ledok.deathshelperld.DeathsHelperLd;
import net.ledok.deathshelperld.server.DeathsHelperLdServer;
import net.neoforged.neoforge.server.permission.nodes.PermissionNode;
import net.neoforged.neoforge.server.permission.nodes.PermissionTypes;

import java.util.LinkedHashMap;
import java.util.Map;

/** The mod's nodes for NeoForge's PermissionAPI; without a permission mod they resolve to operator level 4. */
public final class NeoForgePermissions {

    public static final Map<String, PermissionNode<Boolean>> NODES = new LinkedHashMap<>();

    static {
        for (var node : DeathsHelperLdServer.PERMISSIONS) {
            var name = node.substring(node.indexOf('.') + 1);
            NODES.put(node, new PermissionNode<>(DeathsHelperLd.MOD_ID, name, PermissionTypes.BOOLEAN,
                    (player, uuid, context) -> player != null && player.hasPermissions(DeathsHelperLdServer.DEFAULT_PERMISSION_LEVEL)));
        }
    }

    private NeoForgePermissions() {}
}
