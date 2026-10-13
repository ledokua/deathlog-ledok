package net.ledok.deathshelperld.fabric.client;

import net.ledok.deathshelperld.client.DeathsHelperLdClient;
import net.ledok.deathshelperld.network.DeathLogPackets;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;

public final class DeathsHelperLdFabricClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        DeathsHelperLdClient.init();

        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> DeathsHelperLdClient.onJoin(client));
        // DISCONNECT fires on the network thread when the server drops the connection
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(DeathsHelperLdClient::onDisconnect));

        ScreenEvents.AFTER_INIT.register((client, screen, scaledWidth, scaledHeight) -> {
            var button = DeathsHelperLdClient.extraScreenButton(screen);
            if (button != null) Screens.getButtons(screen).add(button);
        });

        KeyBindingHelper.registerKeyBinding(DeathsHelperLdClient.OPEN_DEATH_SCREEN);
        ClientTickEvents.END_CLIENT_TICK.register(DeathsHelperLdClient::tick);

        ClientPlayNetworking.registerGlobalReceiver(DeathLogPackets.OpenScreen.TYPE,
                (payload, context) -> DeathsHelperLdClient.handleOpenScreen(payload));
        ClientPlayNetworking.registerGlobalReceiver(DeathLogPackets.DeathInfoData.TYPE,
                (payload, context) -> DeathsHelperLdClient.handleDeathInfoData(payload));
    }
}
