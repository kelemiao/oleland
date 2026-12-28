package io.github.kelemiao.oleland.kernel;

import io.github.kelemiao.oleland.mixin.session.ServerLevelAccessor;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockEventData;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.ticks.LevelChunkTicks;
import net.minecraft.world.ticks.ScheduledTick;
import net.minecraft.world.ticks.TickContainerAccess;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Immutable copy of the landing area's pending work, captured after a source tick.
 * Only vanilla registry singletons and immutable values cross the server boundary.
 * Never pop or serialize a live queue, and never load a chunk for a copy.
 */
record LandingTicks(long time, List<ScheduledTick<Block>> blocks,
                    List<ScheduledTick<Fluid>> fluids, List<BlockEventData> events) {
    private static final int LIMIT = 8192;

    static LandingTicks capture(ServerLevel level, ChunkPos centre) {
        List<ScheduledTick<Block>> blocks = new ArrayList<>();
        List<ScheduledTick<Fluid>> fluids = new ArrayList<>();
        for (int x = centre.x - 1; x <= centre.x + 1; x++) {
            for (int z = centre.z - 1; z <= centre.z + 1; z++) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(x, z);
                if (chunk == null) continue;
                copy(chunk.getBlockTicks(), blocks);
                copy(chunk.getFluidTicks(), fluids);
            }
        }
        // LevelChunkTicks uses a heap. Iteration order is not sub-tick order.
        blocks.sort(Comparator.comparingLong(t -> t.subTickOrder()));
        fluids.sort(Comparator.comparingLong(t -> t.subTickOrder()));
        var pending = ((ServerLevelAccessor) level).oleland$blockEvents();
        checkSize(pending.size());
        List<BlockEventData> events = new ArrayList<>();
        for (var event : pending) {
            var p = event.pos();
            if (Math.abs((p.getX() >> 4) - centre.x) <= 1 && Math.abs((p.getZ() >> 4) - centre.z) <= 1)
                events.add(new BlockEventData(p.immutable(),event.block(),event.paramA(),event.paramB()));
        }
        return new LandingTicks(level.getGameTime(), List.copyOf(blocks), List.copyOf(fluids), List.copyOf(events));
    }

    private static void checkSize(int count) {
        if (count > LIMIT) throw new IllegalStateException("Integrated landing queue too large: " + count);
    }

    private static <T> void copy(TickContainerAccess<T> container, List<ScheduledTick<T>> target) {
        if (!(container instanceof LevelChunkTicks<T> queue))
            throw new IllegalStateException("Unsupported integrated tick queue");
        checkSize(queue.count() + target.size());
        if (queue.count() == 0) return;
        queue.getAll().forEach(t -> target.add(new ScheduledTick<>(t.type(), t.pos().immutable(),
                t.triggerTick(), t.priority(), t.subTickOrder())));
    }

    private static LevelChunk loaded(ServerLevel level, BlockPos p) {
        return level.getChunkSource().getChunkNow(p.getX() >> 4, p.getZ() >> 4);
    }

    // Rebase the remaining delay instead of importing the original world's absolute clock.
    // Vanilla owns deduplication, ordering, chunk holds and execution after the barrier opens.
    IntegratedInputs.Restored apply(ServerLevel level) {
        int b = 0, f = 0, e = 0;
        for (var tick : blocks) {
            var p = tick.pos();
            var chunk = loaded(level, p);
            if (chunk == null || !chunk.getBlockState(p).is(tick.type())
                    || level.getBlockTicks().hasScheduledTick(p, tick.type())) continue;
            level.scheduleTick(p, tick.type(), Math.clamp(tick.triggerTick() - time, 0, Integer.MAX_VALUE), tick.priority());
            b++;
        }
        for (var tick : fluids) {
            var p = tick.pos();
            var chunk = loaded(level, p);
            if (chunk == null || chunk.getFluidState(p).getType() != tick.type()
                    || level.getFluidTicks().hasScheduledTick(p, tick.type())) continue;
            level.scheduleTick(p, tick.type(), Math.clamp(tick.triggerTick() - time, 0, Integer.MAX_VALUE), tick.priority());
            f++;
        }
        for (var event : events) {
            var chunk = loaded(level, event.pos());
            if (chunk == null || !chunk.getBlockState(event.pos()).is(event.block())) continue;
            level.blockEvent(event.pos(), event.block(), event.paramA(), event.paramB());
            e++;
        }
        return new IntegratedInputs.Restored(time, b, f, e, blocks.size()+fluids.size()+events.size()-b-f-e);
    }
}
