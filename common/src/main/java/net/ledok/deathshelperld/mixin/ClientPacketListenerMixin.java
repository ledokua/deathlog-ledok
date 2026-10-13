package net.ledok.deathshelperld.mixin;

import com.mojang.blaze3d.systems.RenderSystem;
import net.ledok.deathshelperld.client.DeathsHelperLdClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.CommonListenerCookie;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.game.ClientboundPlayerCombatKillPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientPacketListener.class)
public abstract class ClientPacketListenerMixin extends ClientCommonPacketListenerImpl {

    protected ClientPacketListenerMixin(Minecraft client, Connection connection, CommonListenerCookie connectionState) {
        super(client, connection, connectionState);
    }

    // The handler first runs on the network thread and is re-queued onto the render thread; only record there.
    @Inject(method = "handlePlayerCombatKill", at = @At("HEAD"))
    private void onClientDeath(ClientboundPlayerCombatKillPacket packet, CallbackInfo ci) {
        if (!RenderSystem.isOnRenderThread() || this.minecraft.player == null) return;
        if (packet.playerId() != this.minecraft.player.getId()) return;

        DeathsHelperLdClient.onDeath(packet.message());
    }

}
