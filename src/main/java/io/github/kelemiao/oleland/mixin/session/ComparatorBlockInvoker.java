package io.github.kelemiao.oleland.mixin.session;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.ComparatorBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** A comparator can have a pending analogue change while staying powered. */
@Mixin(ComparatorBlock.class)
public interface ComparatorBlockInvoker {
    @Invoker("calculateOutputSignal")
    int oleland$calculateOutputSignal(Level level, BlockPos pos, BlockState state);
}
