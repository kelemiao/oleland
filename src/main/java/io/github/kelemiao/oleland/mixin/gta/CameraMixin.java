package io.github.kelemiao.oleland.mixin.gta;

import io.github.kelemiao.oleland.gta.GtaAnimation;
import net.minecraft.client.Camera;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * GTA 动画播放期间：原版把镜头摆在玩家身上之后，按动画的时间轴把镜头挪到算好的位置与朝向。
 */
@Mixin(Camera.class)
public abstract class CameraMixin {
    @Inject(method = "setup", at = @At("TAIL"))
    private void oleland$gtaCamera(Level level, Entity focusedEntity, boolean thirdPerson, boolean inverseView,
                                   float tickProgress, CallbackInfo ci) {
        GtaAnimation.CameraFrame frame = GtaAnimation.frame(tickProgress);
        if (frame == null) {
            return;
        }
        CameraAccessor accessor = (CameraAccessor) (Object) this;
        accessor.oleland$setPosition(frame.pos());
        accessor.oleland$setRotation(frame.yaw(), frame.pitch());
    }
}
