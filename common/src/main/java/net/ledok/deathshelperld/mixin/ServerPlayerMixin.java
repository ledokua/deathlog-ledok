package net.ledok.deathshelperld.mixin;

import net.ledok.deathshelperld.server.DeathsHelperLdServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerPlayer.class)
public class ServerPlayerMixin {

    // The first game rule lookup of die(): on NeoForge it comes right after the cancellable LivingDeathEvent (a
    // revive mod saving the player must not leave a log entry), on vanilla/Fabric right after the death game
    // event. Either way before anything is dropped.
    @Inject(method = "die", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;getGameRules()Lnet/minecraft/world/level/GameRules;", ordinal = 0))
    private void onServerDeath(DamageSource source, CallbackInfo ci) {
        DeathsHelperLdServer.onPlayerDeath((ServerPlayer) (Object) this);
    }

}
