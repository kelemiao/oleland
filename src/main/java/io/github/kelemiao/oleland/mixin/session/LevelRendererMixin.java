package io.github.kelemiao.oleland.mixin.session;

import io.github.kelemiao.oleland.sandbox.SandboxSession;
import net.minecraft.client.renderer.LevelRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The renderer knows the sandbox only. A change to the real world would make it draw parts of the
 * sandbox again for nothing, or change the wrong blocks.
 */
@Mixin(LevelRenderer.class)
public abstract class LevelRendererMixin {
    @Inject(method = {"setSectionDirty", "setSectionRangeDirty", "setBlocksDirty", "setSectionDirtyWithNeighbors",
            "setBlockDirty", "destroyBlockProgress"}, at = @At("HEAD"), cancellable = true)
    private void oleland$backgroundDirty(CallbackInfo ci) {
        if (SandboxSession.inRemoteScope()) {
            ci.cancel();
        }
    }
}
