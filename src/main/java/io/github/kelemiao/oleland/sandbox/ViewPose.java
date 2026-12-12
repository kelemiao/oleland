package io.github.kelemiao.oleland.sandbox;

import io.github.kelemiao.oleland.mixin.session.CameraAccessor;
import io.github.kelemiao.oleland.mixin.session.LocalPlayerInputAccessor;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.phys.Vec3;

/**
 * What the player saw at the moment the picture was kept, and the stance they saw it from: where the
 * player stood for the camera to be where it was, how the camera was turned, and what the body was doing.
 *
 * <p>The camera of the last frame drawn is what is on the screen. The pose is taken from there rather
 * than from where the player is by then: while the player moves or turns, the two are a fraction of a
 * tick apart, and the picture is to go on from what was seen, not from a step further.
 *
 * @param feet       where the player's feet were for the camera to be where it was
 * @param eyeHeight  how far above the feet the camera was
 * @param yRot       the camera's horizontal angle, not wrapped
 * @param xRot       the camera's vertical angle
 * @param bodyRot    where the player's body faced
 * @param pose       standing, sneaking, swimming or gliding
 * @param shiftDown  whether the sneak key was down
 * @param sprinting  whether the player was sprinting, which widens the field of view
 */
record ViewPose(Vec3 feet, float eyeHeight, float yRot, float xRot, float bodyRot, Pose pose,
                boolean shiftDown, boolean sprinting, boolean ofPicture) {
    /** How far the camera may be from where the player is by then, and how far turned, to still count. */
    private static final double NEAR_SQUARED = 1.0;
    private static final float TURNED = 45.0F;
    /** Below this, a coordinate is taken as the player's own rather than the camera's arithmetic. */
    private static final double SAME = 1.0e-4;

    /**
     * Takes the pose from the player and the camera on screen.
     *
     * @return the pose, or {@code null} when there is no player
     */
    static ViewPose capture(Minecraft mc) {
        LocalPlayer player = mc.player;
        if (player == null) {
            return null;
        }
        Camera shownBy = mc.gameRenderer.getMainCamera();
        float eyeHeight = player.getEyeHeight();
        Vec3 feet = player.position();
        float yRot = player.getViewYRot(1.0F);
        float xRot = player.getViewXRot(1.0F);
        boolean ofPicture = false;
        float shownEyeHeight = ((CameraAccessor) (Object) shownBy).oleland$eyeHeight();
        if (shownBy.isInitialized() && !shownBy.isDetached() && shownBy.entity() == player && shownEyeHeight > 0.0F) {
            Vec3 shown = shownBy.position();
            float shownYaw = shownBy.yRot();
            float shownPitch = shownBy.xRot();
            // The camera is only good when it belongs to the player as they are now. After a teleport, or
            // with the world not drawn for a while, it is from somewhere else.
            boolean near = shown.distanceToSqr(feet.add(0.0, eyeHeight, 0.0)) < NEAR_SQUARED
                    && Math.abs(Mth.wrapDegrees(shownYaw - yRot)) < TURNED && Math.abs(shownPitch - xRot) < TURNED;
            if (near) {
                double shownFeet = shown.y - shownEyeHeight;
                // Standing still, the player's own coordinates are the exact ones; the camera's are the same
                // up to rounding, which could put them a hair into the block below.
                feet = new Vec3(ownOr(shown.x, feet.x), ownOr(shownFeet, feet.y), ownOr(shown.z, feet.z));
                eyeHeight = shownEyeHeight;
                yRot = shownYaw;
                xRot = shownPitch;
                ofPicture = true;
            }
        }
        return new ViewPose(feet, eyeHeight, yRot, xRot, player.yBodyRot, player.getPose(),
                player.isShiftKeyDown(), player.isSprinting(), ofPicture);
    }

    private static double ownOr(double fromCamera, double own) {
        return Math.abs(fromCamera - own) < SAME ? own : fromCamera;
    }

    /**
     * Puts a player where the picture was taken from, so that the next frame drawn shows the same as
     * the last one the screen had: where the player was a tick ago is set to the same as where they are,
     * so that nothing is interpolated from anywhere else.
     */
    void apply(Minecraft mc, LocalPlayer player) {
        player.setPose(pose);
        player.setShiftKeyDown(shiftDown);
        if (sprinting) {
            // The sprint widens the view, and the picture was taken with it widened. Whether it goes on
            // depends on the keys, as it would have outside.
            ((LocalPlayerInputAccessor) player).oleland$wasSprinting(true);
            player.setSprinting(true);
        }
        player.absSnapTo(feet.x, feet.y, feet.z, yRot, xRot);
        float yaw = player.getYRot();
        player.yHeadRot = yaw;
        player.yHeadRotO = yaw;
        player.yBodyRot = bodyRot;
        player.yBodyRotO = bodyRot;
        CameraAccessor camera = (CameraAccessor) (Object) mc.gameRenderer.getMainCamera();
        camera.oleland$eyeHeight(eyeHeight);
        camera.oleland$eyeHeightOld(eyeHeight);
    }
}
