package io.github.kelemiao.oleland.mixin.session;

import io.github.kelemiao.oleland.sandbox.SandboxSession;
import net.minecraft.client.multiplayer.ClientLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The real world is not shown while the sandbox is. Changes to it must not mark anything for drawing,
 * and must not play sounds or show particles in the sandbox.
 */
@Mixin(ClientLevel.class)
public abstract class ClientLevelMixin {
    @Inject(method = {"sendBlockUpdated", "setBlocksDirty", "setSectionDirtyWithNeighbors", "setSectionRangeDirty",
            "playSeededSound", "playLocalSound", "playPlayerSound", "doAddParticle", "createFireworks",
            "levelEvent", "globalLevelEvent", "destroyBlockProgress", "addDestroyBlockEffect"},
            at = @At("HEAD"), cancellable = true)
    private void oleland$headless(CallbackInfo ci) {
        if (SandboxSession.inRemoteScope()) {
            ci.cancel();
        }
    }
}
