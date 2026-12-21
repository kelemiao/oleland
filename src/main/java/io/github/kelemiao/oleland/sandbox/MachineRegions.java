package io.github.kelemiao.oleland.sandbox;

import io.github.kelemiao.oleland.snapshot.WorldSnapshot;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ObserverBlock;
import net.minecraft.world.level.block.RepeaterBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Connected footprints of moving machinery at the handoff. Only the server releases them. */
final class MachineRegions {
    private final List<Set<Long>> groups = new ArrayList<>();
    private final Set<Long> footprint;
    private volatile Set<Long> held;
    private final Map<Long, Integer> batches = new ConcurrentHashMap<>();
    private final Map<Long, Integer> edges = new ConcurrentHashMap<>();

    static void include(Set<Long> chunks, BlockPos pos) {
        // A piston can push twelve blocks. Include the far end even across a chunk edge.
        for (int x = (pos.getX() - 12) >> 4; x <= (pos.getX() + 12) >> 4; x++) {
            for (int z = (pos.getZ() - 12) >> 4; z <= (pos.getZ() + 12) >> 4; z++) {
                chunks.add(ChunkPos.asLong(x, z));
            }
        }
    }

    MachineRegions(Set<Long> chunks) {
        footprint = Set.copyOf(chunks);
        held = footprint;
        Set<Long> remaining = new HashSet<>(chunks);
        var queue = new ArrayDeque<Long>();
        while (!remaining.isEmpty()) {
            long first = remaining.iterator().next();
            remaining.remove(first);
            queue.add(first);
            Set<Long> group = new HashSet<>();
            while (!queue.isEmpty()) {
                long key = queue.remove();
                group.add(key);
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        long next = ChunkPos.asLong(ChunkPos.getX(key) + dx, ChunkPos.getZ(key) + dz);
                        if (remaining.remove(next)) {
                            queue.add(next);
                        }
                    }
                }
            }
            groups.add(group);
        }
    }

    boolean covers(BlockPos pos) {
        return !footprint.isEmpty() && footprint.contains(ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4));
    }

    boolean waiting() {
        return !held.isEmpty();
    }

    /** Client thread. A busy section broadcasts one batch per server tick. Only use the
     * timing of the first observer or repeater transition during the wait, never replay their states. */
    void observe(ClientboundSectionBlocksUpdatePacket section, WorldSnapshot snapshot) {
        int[] batch = {0};
        section.runUpdates((pos, state) -> {
            if (batch[0] == 0) {
                batch[0] = batches.merge(SectionPos.of(pos).asLong(), 1, Integer::sum);
            }
            if (batch[0] > 8 || !(state.is(Blocks.OBSERVER) || state.is(Blocks.REPEATER))
                    || !holds(ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4))) {
                return;
            }
            BlockState previous = snapshot.getBlockState(pos);
            if (state.is(Blocks.REPEATER)) {
                if (previous.is(Blocks.REPEATER) && !previous.getValue(RepeaterBlock.LOCKED)
                        && previous.getValue(RepeaterBlock.FACING) == state.getValue(RepeaterBlock.FACING)
                        && batch[0] <= previous.getValue(RepeaterBlock.DELAY) * 2
                        && previous.getValue(RepeaterBlock.POWERED) != state.getValue(RepeaterBlock.POWERED)) {
                    edges.putIfAbsent(pos.asLong(), batch[0]);
                }
                return;
            }
            if (batch[0] > 6) {
                return;
            }
            if (previous.is(Blocks.OBSERVER)
                    && previous.getValue(ObserverBlock.FACING) == state.getValue(ObserverBlock.FACING)
                    && (batch[0] <= 2 || !previous.getValue(ObserverBlock.POWERED))
                    && previous.getValue(ObserverBlock.POWERED) != state.getValue(ObserverBlock.POWERED)) {
                edges.putIfAbsent(pos.asLong(), batch[0]);
            }
        });
    }

    int edgeDelay(BlockPos pos, BlockState state) {
        Integer delay = edges.get(pos.asLong());
        if (delay != null) {
            return delay;
        }
        // Two full batches with no rising edge rule out a speculative pulse on
        // a dark observer. A powered observer must still turn itself off.
        return state.is(Blocks.OBSERVER) && batches.getOrDefault(SectionPos.of(pos).asLong(), 0) >= 2 ? -1 : 0;
    }

    boolean holds(long key) {
        return !held.isEmpty() && held.contains(key);
    }

    Set<Long> releaseReady(ToldInFull asking) {
        if (groups.isEmpty()) {
            return Set.of();
        }
        Set<Long> released = new HashSet<>();
        groups.removeIf(group -> {
            for (long key : group) {
                if (asking != null && !asking.toldRound(ChunkPos.getX(key), ChunkPos.getZ(key))) {
                    return false;
                }
            }
            released.addAll(group);
            return true;
        });
        if (!released.isEmpty()) {
            Set<Long> rest = new HashSet<>(held);
            rest.removeAll(released);
            held = Set.copyOf(rest);
        }
        return released;
    }
}
