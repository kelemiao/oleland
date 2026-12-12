package io.github.kelemiao.oleland.mixin.session;

import io.github.kelemiao.oleland.sandbox.SandboxServer;
import net.minecraft.server.level.ChunkMap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Nothing of a sandbox world is kept: its server is stopped without saving, see
 * {@code SandboxServer.stopServer()}, and the world is deleted as soon as the server has stopped. So
 * none of its chunks is ever written to disk, not by the stop and not by a save the server would do
 * while the player is in the sandbox.
 */
@Mixin(ChunkMap.class)
public abstract class ChunkMapMixin {
    @Inject(method = "saveAllChunks(Z)V", at = @At("HEAD"), cancellable = true)
    private void oleland$nothingOfASandboxIsKept(boolean flush, CallbackInfo ci) {
        if (((ChunkMapAccessor) this).oleland$level().getServer() instanceof SandboxServer) {
            ci.cancel();
        }
    }
}
