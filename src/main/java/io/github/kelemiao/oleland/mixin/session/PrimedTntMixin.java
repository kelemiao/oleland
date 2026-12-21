package io.github.kelemiao.oleland.mixin.session;

import io.github.kelemiao.oleland.sandbox.SandboxSession;
import net.minecraft.world.entity.item.PrimedTnt;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The client also counts down the fuse and removes the entity at zero. */
@Mixin(PrimedTnt.class)
public abstract class PrimedTntMixin {
    @Inject(method = "tick()V", at = @At("HEAD"), cancellable = true)
    private void oleland$holdWithMachine(CallbackInfo ci) {
        PrimedTnt tnt = (PrimedTnt) (Object) this;
        if (SandboxSession.holdMotion(tnt.level(), tnt.blockPosition())) {
            ci.cancel();
        }
    }
}
