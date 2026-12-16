package io.github.kelemiao.oleland.mixin.gta;

import net.minecraft.client.Camera;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** 把 GTA 动画算出的镜头位置与朝向放进原版镜头：setPosition / setRotation 是 protected。 */
@Mixin(Camera.class)
public interface CameraAccessor {
    @Invoker("setPosition")
    void oleland$setPosition(Vec3 pos);

    @Invoker("setRotation")
    void oleland$setRotation(float yaw, float pitch);
}
