package net.ledok.deathshelperld.fabric;

import net.ledok.deathshelperld.death_info.DeathInfoPropertyTypes;
import net.ledok.deathshelperld.death_info.SpecialPropertyProvider;
import net.ledok.deathshelperld.fabric.compat.TrinketComponentProperty;
import net.ledok.deathshelperld.network.DeathLogPackets;
import net.ledok.deathshelperld.platform.Platform;
import net.ledok.deathshelperld.server.DeathsHelperLdServer;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;

public final class DeathsHelperLdFabric implements ModInitializer {
    @Override
    public void onInitialize() {
        if (Platform.INSTANCE.isModLoaded("trinkets")) {
            DeathInfoPropertyTypes.register(TrinketComponentProperty.Type.INSTANCE);
            SpecialPropertyProvider.register(TrinketComponentProperty::apply);
        }

        // Payloads (both directions must be registered on both sides).
        PayloadTypeRegistry.playC2S().register(DeathLogPackets.InfoRequest.TYPE, DeathLogPackets.InfoRequest.STREAM_CODEC);
        PayloadTypeRegistry.playC2S().register(DeathLogPackets.RestoreRequest.TYPE, DeathLogPackets.RestoreRequest.STREAM_CODEC);
        PayloadTypeRegistry.playC2S().register(DeathLogPackets.AddRequest.TYPE, DeathLogPackets.AddRequest.STREAM_CODEC);
        PayloadTypeRegistry.playC2S().register(DeathLogPackets.DeletionRequest.TYPE, DeathLogPackets.DeletionRequest.STREAM_CODEC);
        PayloadTypeRegistry.playS2C().register(DeathLogPackets.OpenScreen.TYPE, DeathLogPackets.OpenScreen.STREAM_CODEC);
        PayloadTypeRegistry.playS2C().register(DeathLogPackets.DeathInfoData.TYPE, DeathLogPackets.DeathInfoData.STREAM_CODEC);

        ServerPlayNetworking.registerGlobalReceiver(DeathLogPackets.InfoRequest.TYPE,
                (payload, context) -> DeathsHelperLdServer.handleInfoRequest(context.player(), payload));
        ServerPlayNetworking.registerGlobalReceiver(DeathLogPackets.RestoreRequest.TYPE,
                (payload, context) -> DeathsHelperLdServer.handleRestoreRequest(context.player(), payload));
        ServerPlayNetworking.registerGlobalReceiver(DeathLogPackets.AddRequest.TYPE,
                (payload, context) -> DeathsHelperLdServer.handleAddRequest(context.player(), payload));
        ServerPlayNetworking.registerGlobalReceiver(DeathLogPackets.DeletionRequest.TYPE,
                (payload, context) -> DeathsHelperLdServer.handleDeletionRequest(context.player(), payload));

        ServerLifecycleEvents.SERVER_STARTED.register(DeathsHelperLdServer::onServerStarted);
        ServerLifecycleEvents.SERVER_STOPPED.register(DeathsHelperLdServer::onServerStopped);
        // Server-side logging (and so its commands) only runs on dedicated servers.
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> {
            if (Platform.INSTANCE.isDedicatedServer()) DeathsHelperLdServer.register(dispatcher);
        });
    }
}
