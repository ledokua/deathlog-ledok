package net.ledok.deathshelperld.neoforge.client;

import net.ledok.deathshelperld.DeathsHelperLd;
import net.ledok.deathshelperld.client.DeathsHelperLdClient;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import net.neoforged.neoforge.common.NeoForge;

/** Client-only mod instance; never constructed on a dedicated server. */
@Mod(value = DeathsHelperLd.MOD_ID, dist = Dist.CLIENT)
public final class DeathsHelperLdNeoForgeClient {
    public DeathsHelperLdNeoForgeClient(IEventBus modBus, ModContainer container) {
        DeathsHelperLdClient.init();
        // the "Config" button in NeoForge's mod list
        container.registerExtensionPoint(IConfigScreenFactory.class, (mod, parent) -> DeathsHelperLdClient.configScreen(parent));

        modBus.addListener((RegisterKeyMappingsEvent e) -> e.register(DeathsHelperLdClient.OPEN_DEATH_SCREEN));

        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingIn e) -> DeathsHelperLdClient.onJoin(Minecraft.getInstance()));
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut e) -> DeathsHelperLdClient.onDisconnect());
        NeoForge.EVENT_BUS.addListener((ClientTickEvent.Post e) -> DeathsHelperLdClient.tick(Minecraft.getInstance()));
        NeoForge.EVENT_BUS.addListener((ScreenEvent.Init.Post e) -> {
            var button = DeathsHelperLdClient.extraScreenButton(e.getScreen());
            if (button != null) e.addListener(button);
        });
    }
}
