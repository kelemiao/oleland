package io.github.kelemiao.oleland.mixin.session;

import io.github.kelemiao.oleland.sandbox.LevelHandover;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.SectionOcclusionGraph;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher.RenderSection;
import net.minecraft.client.renderer.culling.Frustum;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

/**
 * What can be seen stays as it was worked out for the real world while the sandbox's chunks arrive,
 * see {@link LevelHandover}. The sandbox is the real world as far as blocks go, so it comes to the same;
 * worked out anew meanwhile it comes to nothing, for the sandbox has no chunks yet.
 */
@Mixin(SectionOcclusionGraph.class)
public abstract class SectionOcclusionGraphMixin {
    @Inject(method = "update", at = @At("HEAD"), cancellable = true)
    private void oleland$notWhileTheChunksArrive(boolean smartCull, Camera camera, Frustum frustum, List<RenderSection> output,
            LongOpenHashSet loadedEmptySections, CallbackInfo ci) {
        if (LevelHandover.isArriving()) {
            ci.cancel();
        }
    }
}
