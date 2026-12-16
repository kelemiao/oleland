package io.github.kelemiao.oleland.gta;

import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.entity.state.HumanoidRenderState;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.phys.Vec3;

/**
 * 把本地玩家模型的渲染状态钉在动画的锚点上（站直、不动、不滑翔），
 * 这样镜头飞到几十格高空时下方那个小人还站在原处。
 */
public final class PinnedPlayerState {
    private PinnedPlayerState() {
    }

    public static void pin(EntityRenderState state, Vec3 anchor, float yaw) {
        if (anchor == null) {
            return;
        }
        state.x = anchor.x;
        state.y = anchor.y;
        state.z = anchor.z;
        state.distanceToCameraSq = 0.0;
        if (state instanceof LivingEntityRenderState living) {
            living.bodyRot = yaw;
            living.yRot = yaw;
            living.xRot = 0.0F;
            living.pose = Pose.STANDING;
            living.isInWater = false;
            living.isAutoSpinAttack = false;
            living.walkAnimationPos = 0.0F;
            living.walkAnimationSpeed = 0.0F;
            living.deathTime = 0.0F;
        }
        if (state instanceof HumanoidRenderState humanoid) {
            humanoid.isFallFlying = false;
            humanoid.isVisuallySwimming = false;
            humanoid.swimAmount = 0.0F;
            humanoid.isCrouching = false;
            humanoid.isPassenger = false;
            humanoid.elytraRotX = 0.0F;
            humanoid.elytraRotY = 0.0F;
            humanoid.elytraRotZ = 0.0F;
            humanoid.isUsingItem = false;
            humanoid.ticksUsingItem = 0.0F;
            humanoid.speedValue = 0.0F;
        }
        if (state instanceof AvatarRenderState avatar) {
            avatar.fallFlyingTimeInTicks = 0.0F;
            avatar.shouldApplyFlyingYRot = false;
            avatar.flyingYRot = 0.0F;
        }
    }
}
