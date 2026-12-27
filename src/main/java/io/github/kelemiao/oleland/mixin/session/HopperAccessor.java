package io.github.kelemiao.oleland.mixin.session;

import net.minecraft.world.level.block.entity.HopperBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(HopperBlockEntity.class)
public interface HopperAccessor {
    @Accessor("cooldownTime") int oleland$cooldown();
}
