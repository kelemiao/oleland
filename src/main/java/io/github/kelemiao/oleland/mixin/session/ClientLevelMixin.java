package io.github.kelemiao.oleland.mixin.session;

import io.github.kelemiao.oleland.sandbox.SandboxSession;
import net.minecraft.client.multiplayer.ClientLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The real world is not shown while the sandbox is. Changes to it must not play sounds or show
 * particles in the sandbox. That a section of it is to be drawn again is left to the renderer, which
 * keeps it apart until the real world is back, see LevelHandover.
 */
@Mixin(ClientLevel.class)
public abstract class ClientLevelMixin {
    @Inject(method = {"sendBlockUpdated", "playSeededSound", "playLocalSound", "playPlayerSound", "doAddParticle",
            "createFireworks", "levelEvent", "globalLevelEvent", "destroyBlockProgress", "addDestroyBlockEffect"},
            at = @At("HEAD"), cancellable = true)
    private void oleland$headless(CallbackInfo ci) {
        if (SandboxSession.inRemoteScope()) {
            ci.cancel();
        }
    }
}
