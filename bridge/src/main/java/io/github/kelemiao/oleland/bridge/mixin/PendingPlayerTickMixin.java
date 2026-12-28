package io.github.kelemiao.oleland.bridge.mixin;

import io.github.kelemiao.oleland.bridge.PlayerTransferHold;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerPlayer.class)
abstract class PendingPlayerTickMixin {
    @Inject(method="doTick",at=@At("HEAD"),cancellable=true)
    private void olelandBridge$holdUnverifiedGameplay(CallbackInfo ci) {
        if(PlayerTransferHold.holding((ServerPlayer)(Object)this))ci.cancel();
    }
}
