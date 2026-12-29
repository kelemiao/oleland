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
                    List<ScheduledTick<Fluid>> fluids, List<BlockEventData> events,
                    int loadedSources,int inactiveSources,int unpackedMissing,int ambiguousOrders) {
    private static final int LIMIT = 8192;

    static LandingTicks capture(ServerLevel level, ChunkPos centre) {
        List<ScheduledTick<Block>> blocks = new ArrayList<>();
        List<ScheduledTick<Fluid>> fluids = new ArrayList<>();
        int loadedSources=0,inactiveSources=0,unpackedMissing=0;
        for (int x = centre.x - 1; x <= centre.x + 1; x++) {
            for (int z = centre.z - 1; z <= centre.z + 1; z++) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(x, z);
                if (chunk == null) continue;
                loadedSources++;if(!level.getChunkSource().isPositionTicking(chunk.getPos().toLong()))inactiveSources++;
                unpackedMissing+=copy(chunk.getBlockTicks(), blocks);
                unpackedMissing+=copy(chunk.getFluidTicks(), fluids);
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
        return new LandingTicks(level.getGameTime(), List.copyOf(blocks), List.copyOf(fluids), List.copyOf(events),
                loadedSources,inactiveSources,unpackedMissing,ambiguous(blocks,level.getGameTime())+ambiguous(fluids,level.getGameTime()));
    }

    private record Tie(long due,int priority,long order){}
    private static int ambiguous(List<? extends ScheduledTick<?>> ticks,long now){
        var seen=new java.util.HashSet<Tie>();int unknown=0;
        for(var t:ticks)if(!seen.add(new Tie(Math.max(now+1,t.triggerTick()),t.priority().getValue(),t.subTickOrder())))unknown++;
        return unknown;
    }
    private static void checkSize(int count) {
        if (count > LIMIT) throw new IllegalStateException("Integrated landing queue too large: " + count);
    }

    private static <T> int copy(TickContainerAccess<T> container, List<ScheduledTick<T>> target) {
        if (!(container instanceof LevelChunkTicks<T> queue))
            throw new IllegalStateException("Unsupported integrated tick queue");
        checkSize(queue.count() + target.size());
        if (queue.count() == 0) return 0;
        int before=target.size();
        queue.getAll().forEach(t -> target.add(new ScheduledTick<>(t.type(), t.pos().immutable(),
                t.triggerTick(), t.priority(), t.subTickOrder())));
        return queue.count()-(target.size()-before);
    }

    private static LevelChunk loaded(ServerLevel level, BlockPos p) {
        return level.getChunkSource().getChunkNow(p.getX() >> 4, p.getZ() >> 4);
    }

    // Rebase the remaining delay instead of importing the original world's absolute clock.
    // Vanilla owns deduplication, ordering, chunk holds and execution after the barrier opens.
    IntegratedInputs.Restored apply(ServerLevel level) {
        int b = 0, f = 0, e = 0, missing = 0, mismatch = 0, overlap = 0;
        for (var tick : blocks) {
            var p = tick.pos();
            var chunk = loaded(level, p);
            if(chunk==null){missing++;continue;}
            if(!chunk.getBlockState(p).is(tick.type())){mismatch++;continue;}
            if(level.getBlockTicks().hasScheduledTick(p,tick.type())){overlap++;continue;}
            level.scheduleTick(p, tick.type(), Math.clamp(tick.triggerTick() - time, 0, Integer.MAX_VALUE), tick.priority());
            b++;
        }
        for (var tick : fluids) {
            var p = tick.pos();
            var chunk = loaded(level, p);
            if(chunk==null){missing++;continue;}
            if(chunk.getFluidState(p).getType()!=tick.type()){mismatch++;continue;}
            if(level.getFluidTicks().hasScheduledTick(p,tick.type())){overlap++;continue;}
            level.scheduleTick(p, tick.type(), Math.clamp(tick.triggerTick() - time, 0, Integer.MAX_VALUE), tick.priority());
            f++;
        }
        for (var event : events) {
            var chunk = loaded(level, event.pos());
            if(chunk==null){missing++;continue;}
            if(!chunk.getBlockState(event.pos()).is(event.block())){mismatch++;continue;}
            if(((ServerLevelAccessor)level).oleland$blockEvents().contains(event)){overlap++;continue;}
            level.blockEvent(event.pos(), event.block(), event.paramA(), event.paramB());
            e++;
        }
        return new IntegratedInputs.Restored(time,b,f,e,loadedSources,inactiveSources,unpackedMissing,ambiguousOrders,missing,mismatch,overlap);
    }
}
