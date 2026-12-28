package io.github.kelemiao.oleland.bridge.mixin;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.entity.EntityTickList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ServerLevel.class)
public interface EntityTickListAccessor {
    @Accessor("entityTickList")
    EntityTickList olelandBridge$entityTicks();
}
