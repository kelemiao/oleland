package io.github.kelemiao.oleland.mixin.session;

import net.minecraft.client.Camera;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * How high the camera is above the player's feet. Vanilla approaches that height by halves each tick,
 * which is what makes crouching and standing up look smooth; the sandbox's player is put at the height
 * the camera has reached, so that it does not move at all when the world changes under it.
 */
@Mixin(Camera.class)
public interface CameraAccessor {
    @Accessor("eyeHeight")
    float oleland$eyeHeight();

    @Accessor("eyeHeight")
    void oleland$eyeHeight(float height);

    @Accessor("eyeHeightOld")
    void oleland$eyeHeightOld(float height);
}
