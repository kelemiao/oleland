package io.github.kelemiao.oleland.mixin.session;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Input;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The last input the player sent to a server, so that entering the sandbox can reset it. */
@Mixin(LocalPlayer.class)
public interface LocalPlayerInputAccessor {
    @Accessor("xLast")
    double oleland$getXLast();

    @Accessor("xLast")
    void oleland$setXLast(double value);

    @Accessor("yLast")
    double oleland$getYLast();

    @Accessor("yLast")
    void oleland$setYLast(double value);

    @Accessor("zLast")
    double oleland$getZLast();

    @Accessor("zLast")
    void oleland$setZLast(double value);

    @Accessor("yRotLast")
    float oleland$getYRotLast();

    @Accessor("yRotLast")
    void oleland$setYRotLast(float value);

    @Accessor("xRotLast")
    float oleland$getXRotLast();

    @Accessor("xRotLast")
    void oleland$setXRotLast(float value);

    @Accessor("lastOnGround")
    boolean oleland$getLastOnGround();

    @Accessor("lastOnGround")
    void oleland$setLastOnGround(boolean value);

    @Accessor("lastHorizontalCollision")
    boolean oleland$getLastHorizontalCollision();

    @Accessor("lastHorizontalCollision")
    void oleland$setLastHorizontalCollision(boolean value);

    @Accessor("positionReminder")
    int oleland$getPositionReminder();

    @Accessor("positionReminder")
    void oleland$setPositionReminder(int value);

    @Accessor("lastSentInput")
    void oleland$lastInput(Input input);

    @Accessor("wasSprinting")
    void oleland$wasSprinting(boolean sprinting);
}
