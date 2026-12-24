package io.github.kelemiao.oleland.mixin.session;

import io.github.kelemiao.oleland.sandbox.SandboxEdges;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.core.SectionPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(SectionRenderDispatcher.RenderSection.class)
abstract class RenderSectionMixin {
    @Inject(method = "doesChunkExistAt(J)Z", at = @At("RETURN"), cancellable = true, require = 0)
    private void oleland$edge(long neighbor, CallbackInfoReturnable<Boolean> result) {
        if (result.getReturnValueZ()) return;
        long center = ((SectionRenderDispatcher.RenderSection) (Object) this).getSectionNode();
        if (SandboxEdges.outside(null, SectionPos.x(center), SectionPos.z(center),
                SectionPos.x(neighbor), SectionPos.z(neighbor))) result.setReturnValue(true);
    }
}
