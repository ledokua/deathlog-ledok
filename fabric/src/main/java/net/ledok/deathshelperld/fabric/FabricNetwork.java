package net.ledok.deathshelperld.fabric;

import net.ledok.deathshelperld.fabric.client.FabricClientNetwork;
import net.ledok.deathshelperld.platform.Network;
import net.fabricmc.api.EnvType;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;

/** The client-side half lives in {@link FabricClientNetwork}, only ever called on the physical client. */
public final class FabricNetwork implements Network {
    @Override
    public void sendToPlayer(ServerPlayer player, CustomPacketPayload payload) {
        ServerPlayNetworking.send(player, payload);
    }

    @Override
    public boolean canSendToPlayer(ServerPlayer player, CustomPacketPayload.Type<?> type) {
        return ServerPlayNetworking.canSend(player, type);
    }

    @Override
    public boolean canSendToServer(CustomPacketPayload.Type<?> type) {
        return isClient() && FabricClientNetwork.canSend(type);
    }

    @Override
    public void sendToServer(CustomPacketPayload payload) {
        if (isClient()) FabricClientNetwork.send(payload);
    }

    private static boolean isClient() {
        return FabricLoader.getInstance().getEnvironmentType() == EnvType.CLIENT;
    }
}
