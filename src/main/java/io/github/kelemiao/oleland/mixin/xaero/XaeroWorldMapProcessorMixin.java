package io.github.kelemiao.oleland.mixin.xaero;

import io.github.kelemiao.oleland.sandbox.SandboxSession;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Refuses a sandbox server's level id even if one reaches XAero outside its custom channel. */
@Pseudo
@Mixin(targets = "xaero.map.MapProcessor")
public abstract class XaeroWorldMapProcessorMixin {
    @Inject(method = "onServerLevelId", at = @At("HEAD"), cancellable = true)
    private void oleland$keepTheRealLevelId(int id, CallbackInfo ci) {
        if (SandboxSession.isSandboxInCharge() || SandboxSession.isHandlingSandboxPacket()) {
            ci.cancel();
        }
    }
}
