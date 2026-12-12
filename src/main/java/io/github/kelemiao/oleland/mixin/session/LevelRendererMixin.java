package io.github.kelemiao.oleland.mixin.session;

import io.github.kelemiao.oleland.sandbox.LevelHandover;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The renderer hands what it has drawn from the real world to the sandbox and back, see
 * {@link LevelHandover}, and is told about a change in the world that is not on the screen only when
 * that world is back: drawing it again meanwhile would make the section from the wrong blocks.
 */
@Mixin(LevelRenderer.class)
public abstract class LevelRendererMixin {
    @Inject(method = "setLevel", at = @At("HEAD"), cancellable = true)
    private void oleland$keepWhatIsDrawn(ClientLevel level, CallbackInfo ci) {
        if (!LevelHandover.settingLevel((LevelRenderer) (Object) this, level)) {
            ci.cancel();
        }
    }

    /** Vanilla's answer to a new world is to draw everything again; not while the world is handed over. */
    @Inject(method = "allChanged", at = @At("HEAD"), cancellable = true)
    private void oleland$notWhileHandingOver(CallbackInfo ci) {
        if (LevelHandover.isAdopting()) {
            ci.cancel();
        }
    }

    /**
     * A chunk that arrives has vanilla work out anew what can be seen from its neighbours. That brings
     * sections into view that the camera does not see, only to have them drawn although nothing
     * changed. The sandbox begins with every mesh of the real world, so its chunks bring nothing to see.
     */
    @Inject(method = "onChunkReadyToRender", at = @At("HEAD"), cancellable = true)
    private void oleland$chunksBringNothingToSee(ChunkPos pos, CallbackInfo ci) {
        if (LevelHandover.isArriving()) {
            ci.cancel();
        }
    }

    /**
     * Every mark that a section is to be drawn again ends here, from a block that changed, from light
     * that arrived, from a chunk that came.
     */
    @Inject(method = "setSectionDirty(IIIZ)V", at = @At("HEAD"), cancellable = true)
    private void oleland$whichWorld(int x, int y, int z, boolean rerender, CallbackInfo ci) {
        if (!LevelHandover.sectionChanged(x, y, z)) {
            ci.cancel();
        }
    }

    /** The cracks of someone mining in the real world are not on the sandbox's picture. */
    @Inject(method = "destroyBlockProgress", at = @At("HEAD"), cancellable = true)
    private void oleland$noCrackingInBackground(int breakerId, BlockPos pos, int progress, CallbackInfo ci) {
        if (SandboxSession.inRemoteScope()) {
            ci.cancel();
        }
    }
}
