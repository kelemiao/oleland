package io.github.kelemiao.oleland.mixin.timestop;

import io.github.kelemiao.oleland.surge.SurgeEffect;
import io.github.kelemiao.oleland.timestop.TimeStopEffect;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 世界画完之后、GUI 之前，叠加时停的后处理。 */
@Mixin(GameRenderer.class)
public abstract class GameRendererMixin {
    // Once the hand pass starts Minecraft clears the world depth buffer.
    @Inject(method = "renderLevel", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/LevelRenderer;renderLevel(Lcom/mojang/blaze3d/resource/GraphicsResourceAllocator;Lnet/minecraft/client/DeltaTracker;ZLnet/minecraft/client/Camera;Lorg/joml/Matrix4f;Lorg/joml/Matrix4f;Lorg/joml/Matrix4f;Lcom/mojang/blaze3d/buffers/GpuBufferSlice;Lorg/joml/Vector4f;Z)V",
            shift = At.Shift.AFTER))
    private void oleland$surge(DeltaTracker delta, CallbackInfo ci,
            @com.llamalad7.mixinextras.sugar.Local(ordinal = 0) org.joml.Matrix4f projection) {
        SurgeEffect.render(Minecraft.getInstance(), projection);
    }

    @Inject(method = "renderLevel", at = @At("RETURN"))
    private void oleland$renderTimeStop(DeltaTracker deltaTracker, CallbackInfo ci) {
        TimeStopEffect.renderWorld(Minecraft.getInstance());
    }
}
