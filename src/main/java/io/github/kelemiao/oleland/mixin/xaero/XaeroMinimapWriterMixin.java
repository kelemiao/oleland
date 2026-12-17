package io.github.kelemiao.oleland.mixin.xaero;

import io.github.kelemiao.oleland.sandbox.SandboxSession;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Prevents the sandbox's temporary world from being written into the real server's minimap data. */
@Pseudo
@Mixin(targets = "xaero.common.minimap.write.MinimapWriter")
public abstract class XaeroMinimapWriterMixin {
    @Inject(method = "onRender", at = @At("HEAD"), cancellable = true)
    private void oleland$freezeTheRealMap(CallbackInfo ci) {
        if (SandboxSession.isSandboxInCharge() || SandboxSession.isHandlingSandboxPacket()) {
            ci.cancel();
        }
    }
}
