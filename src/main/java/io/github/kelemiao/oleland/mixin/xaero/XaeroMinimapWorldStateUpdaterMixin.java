package io.github.kelemiao.oleland.mixin.xaero;

import io.github.kelemiao.oleland.sandbox.SandboxSession;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Keeps the minimap's world identity tied to the real server. */
@Pseudo
@Mixin(targets = "xaero.hud.minimap.world.state.MinimapWorldStateUpdater")
public abstract class XaeroMinimapWorldStateUpdaterMixin {
    @Inject(method = "onServerLevelId", at = @At("HEAD"), cancellable = true)
    private void oleland$keepTheRealLevelId(int id, CallbackInfo ci) {
        if (SandboxSession.isSandboxInCharge() || SandboxSession.isHandlingSandboxPacket()) {
            ci.cancel();
        }
    }
}
