package io.github.kelemiao.oleland.mixin.timestop;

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
    @Inject(method = "renderLevel", at = @At("RETURN"))
    private void oleland$renderTimeStop(DeltaTracker deltaTracker, CallbackInfo ci) {
        TimeStopEffect.renderWorld(Minecraft.getInstance());
    }
}
