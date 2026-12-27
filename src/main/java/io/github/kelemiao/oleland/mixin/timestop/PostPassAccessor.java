package io.github.kelemiao.oleland.mixin.timestop;

import com.mojang.blaze3d.buffers.GpuBuffer;
import net.minecraft.client.renderer.PostPass;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.Map;

/** 一个 pass 的 custom uniform 缓冲（可写，HashMap）。 */
@Mixin(PostPass.class)
public interface PostPassAccessor {
    @Accessor("pipeline")
    com.mojang.blaze3d.pipeline.RenderPipeline oleland$pipeline();

    @Accessor("customUniforms")
    Map<String, GpuBuffer> oleland$getCustomUniforms();
}
