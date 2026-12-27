package io.github.kelemiao.oleland.kernel;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.piston.PistonHeadBlock;
import net.minecraft.world.level.block.piston.PistonMovingBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.PistonType;
import net.minecraft.world.level.material.PushReaction;

import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** Read-only evidence for an early handoff. Unknown or compound strokes keep the normal wait. */
public final class PistonHandoff {
    private PistonHandoff() {}

    /** Caller has checked the three positions are in loaded chunks and the packet burst has ended. */
    public static boolean complete(BlockPos base, Direction facing, boolean extending,
                                   List<Map.Entry<BlockPos, BlockState>> moves,
                                   Function<BlockPos, BlockState> wire, BlockGetter client) {
        if (moves.size() != 1) return false;
        BlockPos head = base.relative(facing);
        BlockPos far = head.relative(facing);
        var move = moves.getFirst();
        if (!move.getKey().equals(extending ? head : far)) return false;
        BlockState payload = move.getValue();
        if (payload.isAir() || payload.hasBlockEntity() || payload.getPistonPushReaction() != PushReaction.NORMAL
                || payload.is(Blocks.HONEY_BLOCK) || payload.is(Blocks.SLIME_BLOCK) || payload.is(Blocks.TNT)
                || payload.getBlock() instanceof PistonBaseBlock) return false;

        BlockState piston = wire.apply(base);
        boolean sticky = piston.is(Blocks.STICKY_PISTON);
        if ((!sticky && !(extending && piston.is(Blocks.PISTON))) || piston.getValue(PistonBaseBlock.FACING) != facing)
            return false;
        BlockState front = wire.apply(head);
        BlockState end = wire.apply(far);
        boolean extended = piston.getValue(PistonBaseBlock.EXTENDED);
        boolean landed = extending ? extended && isHead(front, facing, sticky) && end == payload
                                    : !extended && front == payload && end.is(Blocks.AIR);
        if (landed) {
            return client.getBlockState(base) == piston && client.getBlockState(head) == front
                    && client.getBlockState(far) == end;
        }

        // The wire can still show the old head and an empty destination while the
        // client's vanilla block event holds both halves at one common progress.
        if (!extended || !end.is(Blocks.AIR)) return false;
        if (extending ? front != payload || client.getBlockState(base) != piston
                      : !isHead(front, facing, true) || client.getBlockState(far) != end) return false;
        PistonMovingBlockEntity source = moving(client, extending ? head : base, facing, extending, true);
        PistonMovingBlockEntity load = moving(client, extending ? far : head, facing, extending, false);
        if (source == null || load == null || load.getMovedState() != payload) return false;
        if (extending ? !isHead(source.getMovedState(), facing, sticky)
                      : source.getMovedState() != piston.setValue(PistonBaseBlock.EXTENDED, false)) return false;
        float progress = source.getProgress(1.0F);
        return progress >= 0 && progress <= 1 && progress == load.getProgress(1.0F);
    }

    private static boolean isHead(BlockState state, Direction facing, boolean sticky) {
        return state.is(Blocks.PISTON_HEAD) && !state.getValue(PistonHeadBlock.SHORT)
                && state.getValue(PistonHeadBlock.FACING) == facing
                && state.getValue(PistonHeadBlock.TYPE) == (sticky ? PistonType.STICKY : PistonType.DEFAULT);
    }

    private static PistonMovingBlockEntity moving(BlockGetter client, BlockPos pos, Direction facing,
                                                   boolean extending, boolean source) {
        BlockState block = client.getBlockState(pos);
        if (!block.is(Blocks.MOVING_PISTON) || block.getValue(PistonBaseBlock.FACING) != facing
                || !(client.getBlockEntity(pos) instanceof PistonMovingBlockEntity motion)
                || motion.isRemoved() || motion.getBlockState() != block || !motion.getBlockPos().equals(pos)
                || motion.isSourcePiston() != source || motion.getDirection() != facing
                || motion.isExtending() != extending) return null;
        return motion;
    }
}
