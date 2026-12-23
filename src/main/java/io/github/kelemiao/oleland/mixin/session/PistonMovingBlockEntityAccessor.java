package io.github.kelemiao.oleland.mixin.session;

import net.minecraft.world.level.block.piston.PistonMovingBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The moving piston's current progress, which a client advances on its own each tick. */
@Mixin(PistonMovingBlockEntity.class)
public interface PistonMovingBlockEntityAccessor {
    @Accessor("progress")
    float oleland$progress();

    @Accessor("progress")
    void oleland$setProgress(float progress);
}
