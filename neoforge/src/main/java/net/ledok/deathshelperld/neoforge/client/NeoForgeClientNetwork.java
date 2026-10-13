package net.ledok.deathshelperld.neoforge.client;

import net.minecraft.client.Minecraft;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** Client-only networking checks; never loaded on a dedicated server. */
public final class NeoForgeClientNetwork {
    private NeoForgeClientNetwork() {}

    public static boolean canSend(CustomPacketPayload.Type<?> type) {
        var connection = Minecraft.getInstance().getConnection();
        return connection != null && connection.hasChannel(type);
    }
}
