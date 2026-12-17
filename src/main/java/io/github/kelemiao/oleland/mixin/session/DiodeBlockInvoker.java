package io.github.kelemiao.oleland.mixin.session;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.DiodeBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Exposes whether a repeater/comparator's input is currently on, for wakeup collecting. */
@Mixin(DiodeBlock.class)
public interface DiodeBlockInvoker {
    @Invoker("shouldTurnOn")
    boolean oleland$shouldTurnOn(Level level, BlockPos pos, BlockState state);
}
