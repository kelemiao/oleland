package io.github.kelemiao.oleland.mixin.gta;

import io.github.kelemiao.oleland.gta.GtaAnimation;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** 本地玩家模型被钉在别处时，别因为「离镜头太远 / 不在视锥里」就不画它。 */
@Mixin(EntityRenderDispatcher.class)
public abstract class EntityRenderDispatcherMixin {
    @Inject(method = "shouldRender", at = @At("HEAD"), cancellable = true)
    private void oleland$keepThePinnedPlayerVisible(Entity entity, Frustum frustum, double x, double y, double z,
                                                    CallbackInfoReturnable<Boolean> cir) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null && entity == mc.player && GtaAnimation.shouldPinPlayerModel()) {
            cir.setReturnValue(true);
        }
    }
}
