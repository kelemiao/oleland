package io.github.kelemiao.oleland.mixin.session;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.RedstoneTorchBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Exposes whether a redstone torch is being powered, for wakeup collecting. */
@Mixin(RedstoneTorchBlock.class)
public interface RedstoneTorchBlockInvoker {
    @Invoker("hasNeighborSignal")
    boolean oleland$hasNeighborSignal(Level level, BlockPos pos, BlockState state);
}
