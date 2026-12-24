package net.ledok.deathshelperld.neoforge;

import net.ledok.deathshelperld.DeathsHelperLd;
import net.ledok.deathshelperld.death_info.DeathInfoPropertyTypes;
import net.ledok.deathshelperld.death_info.SpecialPropertyProvider;
import net.ledok.deathshelperld.neoforge.client.NeoForgeClientPayloads;
import net.ledok.deathshelperld.neoforge.compat.CuriosProperty;
import net.ledok.deathshelperld.network.DeathLogPackets;
import net.ledok.deathshelperld.platform.Platform;
import net.ledok.deathshelperld.server.DeathsHelperLdServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import net.neoforged.neoforge.server.permission.events.PermissionGatherEvent;
import net.neoforged.neoforge.server.permission.nodes.PermissionNode;

@Mod(DeathsHelperLd.MOD_ID)
public final class DeathsHelperLdNeoForge {
    public DeathsHelperLdNeoForge(IEventBus modBus) {
        if (Platform.INSTANCE.isModLoaded("curios")) {
            DeathInfoPropertyTypes.register(CuriosProperty.Type.INSTANCE);
            SpecialPropertyProvider.register(CuriosProperty::apply);
        }

        modBus.addListener(DeathsHelperLdNeoForge::registerPayloads);

        NeoForge.EVENT_BUS.addListener((ServerStartedEvent e) -> DeathsHelperLdServer.onServerStarted(e.getServer()));
        NeoForge.EVENT_BUS.addListener((ServerStoppedEvent e) -> DeathsHelperLdServer.onServerStopped(e.getServer()));
        // Server-side logging (and so its commands) only runs on dedicated servers.
        NeoForge.EVENT_BUS.addListener((RegisterCommandsEvent e) -> {
            if (Platform.INSTANCE.isDedicatedServer()) DeathsHelperLdServer.register(e.getDispatcher());
        });
        NeoForge.EVENT_BUS.addListener((PermissionGatherEvent.Nodes e) -> e.addNodes(NeoForgePermissions.NODES.values().toArray(PermissionNode[]::new)));
    }

    /**
     * Both directions on both sides. Optional: the mod works on either side alone, so clients and servers
     * without it must still connect. Client-bound handlers only name {@link NeoForgeClientPayloads} inside
     * lambda bodies, which a dedicated server never runs.
     */
    private static void registerPayloads(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar r = event.registrar(DeathsHelperLd.MOD_ID).optional();
        r.playToServer(DeathLogPackets.InfoRequest.TYPE, DeathLogPackets.InfoRequest.STREAM_CODEC,
                (p, ctx) -> DeathsHelperLdServer.handleInfoRequest(player(ctx), p));
        r.playToServer(DeathLogPackets.RestoreRequest.TYPE, DeathLogPackets.RestoreRequest.STREAM_CODEC,
                (p, ctx) -> DeathsHelperLdServer.handleRestoreRequest(player(ctx), p));
        r.playToServer(DeathLogPackets.AddRequest.TYPE, DeathLogPackets.AddRequest.STREAM_CODEC,
                (p, ctx) -> DeathsHelperLdServer.handleAddRequest(player(ctx), p));
        r.playToServer(DeathLogPackets.DeletionRequest.TYPE, DeathLogPackets.DeletionRequest.STREAM_CODEC,
                (p, ctx) -> DeathsHelperLdServer.handleDeletionRequest(player(ctx), p));

        r.playToClient(DeathLogPackets.OpenScreen.TYPE, DeathLogPackets.OpenScreen.STREAM_CODEC, (p, ctx) -> NeoForgeClientPayloads.openScreen(p));
        r.playToClient(DeathLogPackets.DeathInfoData.TYPE, DeathLogPackets.DeathInfoData.STREAM_CODEC, (p, ctx) -> NeoForgeClientPayloads.deathInfo(p));
    }

    private static ServerPlayer player(IPayloadContext ctx) {
        return (ServerPlayer) ctx.player();
    }
}
