package io.github.kelemiao.oleland.mixin.gta;

import io.github.kelemiao.oleland.gta.GtaAnimation;
import io.github.kelemiao.oleland.gta.PinnedPlayerState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** GTA 动画把本地玩家模型钉在锚点上时，压平渲染状态里的动作与朝向。 */
@Mixin(EntityRenderer.class)
public abstract class EntityRendererMixin {
    @Inject(method = "finalizeRenderState", at = @At("TAIL"))
    private void oleland$pinLocalPlayer(Entity entity, EntityRenderState state, CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || entity != mc.player || !GtaAnimation.shouldPinPlayerModel()) {
            return;
        }
        PinnedPlayerState.pin(state, GtaAnimation.pinnedPlayerPos(), GtaAnimation.pinnedPlayerYaw());
    }
}
