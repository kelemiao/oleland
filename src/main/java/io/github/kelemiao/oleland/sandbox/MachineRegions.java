package io.github.kelemiao.oleland.sandbox;

import io.github.kelemiao.oleland.snapshot.WorldSnapshot;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ObserverBlock;
import net.minecraft.world.level.block.RepeaterBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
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
    // One overworld lava tick. Packet batches are estimates and must fit in the delay mask.
    static final int OBSERVATION_TICKS = 30;
    private int latestBatch;
    private final Set<Long> formingStone = ConcurrentHashMap.newKeySet();
    private int waitingTicks;
    private final Map<BlockPos, Set<Integer>> stone = new ConcurrentHashMap<>();
    private final Map<Long, Integer> batches = new ConcurrentHashMap<>();
    private final Map<BlockPos, BlockState> signals = new ConcurrentHashMap<>();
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

    // Only called on the client before activation, before releaseReady can mutate groups.
    Set<Long> dependenciesNear(int x, int z) {
        Set<Long> required = new HashSet<>();
        for (Set<Long> group : groups) {
            if (group.stream().noneMatch(k -> Math.abs(ChunkPos.getX(k) - x) <= 1
                    && Math.abs(ChunkPos.getZ(k) - z) <= 1)) continue;
            for (long key : group) {
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        required.add(ChunkPos.asLong(ChunkPos.getX(key) + dx, ChunkPos.getZ(key) + dz));
                    }
                }
            }
        }
        return required;
    }

    boolean waiting() {
        return !held.isEmpty();
    }

    /** Client thread. A busy section broadcasts one batch per server tick. Only use the
     * timing of the first observer or repeater transition during the wait, never replay their states. */
    void observe(ClientboundSectionBlocksUpdatePacket section, WorldSnapshot snapshot) {
        int[] batch = {0};
        section.runUpdates((pos, state) -> {
            if (batch[0] == 0) batch[0] = nextBatch(pos);
            if (batch[0] > 0) observeAt(pos, state, snapshot, batch[0]);
        });
    }

    // A section changing just one block uses a different packet for the same tick.
    void observe(BlockPos pos, BlockState state, WorldSnapshot snapshot) {
        int batch = nextBatch(pos);
        if (batch > 0) observeAt(pos, state, snapshot, batch);
    }

    private int nextBatch(BlockPos pos) {
        if (!holds(ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4))) return -1;
        long key = SectionPos.of(pos).asLong();
        latestBatch = Math.max(latestBatch, batches.getOrDefault(key, 0) + 1);
        batches.put(key, latestBatch);
        return latestBatch;
    }

    void finishSignals(Set<Long> released, java.util.function.BiConsumer<BlockPos, BlockState> apply) {
        signals.forEach((pos, state) -> {
            if (released.contains(new ChunkPos(pos).toLong()) && signals.remove(pos, state)) apply.accept(pos, state);
        });
    }

    private void observeAt(BlockPos pos, BlockState state, WorldSnapshot snapshot, int batch) {
        // The first broadcast also carries direct effects of piston events that
        // happened after the previous broadcast. Never import later pulses.
        if (batch == 1 && (state.is(Blocks.REDSTONE_WIRE) || state.is(Blocks.NOTE_BLOCK))
                && snapshot.getBlockState(pos).is(state.getBlock())) {
            signals.put(pos.immutable(), state);
        }
        if (batch <= OBSERVATION_TICKS && state.is(Blocks.COBBLESTONE) && covers(pos)) {
            formingStone.add(ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4));
            stone.computeIfAbsent(pos.immutable(), k -> ConcurrentHashMap.newKeySet()).add(batch);
        }
        if (batch > 8 || !(state.is(Blocks.OBSERVER) || state.is(Blocks.REPEATER))
                || !holds(ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4))) {
            return;
        }
        BlockState previous = snapshot.getBlockState(pos);
        if (state.is(Blocks.REPEATER)) {
            if (previous.is(Blocks.REPEATER) && !previous.getValue(RepeaterBlock.LOCKED)
                    && previous.getValue(RepeaterBlock.FACING) == state.getValue(RepeaterBlock.FACING)
                    && batch <= previous.getValue(RepeaterBlock.DELAY) * 2
                    && previous.getValue(RepeaterBlock.POWERED) != state.getValue(RepeaterBlock.POWERED)) {
                edges.putIfAbsent(pos.asLong(), batch);
            }
            return;
        }
        if (batch > 6) {
            return;
        }
        if (previous.is(Blocks.OBSERVER)
                && previous.getValue(ObserverBlock.FACING) == state.getValue(ObserverBlock.FACING)
                && (batch <= 2 || !previous.getValue(ObserverBlock.POWERED))
                && previous.getValue(ObserverBlock.POWERED) != state.getValue(ObserverBlock.POWERED)) {
            edges.putIfAbsent(pos.asLong(), batch);
        }
    }

    /**
     * Source fluid ticks are absent from chunk data. A cobblestone generator can share
     * several lava sources between cells. Infer one initial tick per source from the
     * observed formation times, keeping sources feeding the same cell out of each
     * other's slots. Vanilla handles all subsequent flow and player edits.
     */
    void restoreLava(ServerLevel level, Set<Long> released) {
        if (stone.isEmpty()) return;
        Map<BlockPos, Set<BlockPos>> sources = new HashMap<>();
        Map<BlockPos, Set<BlockPos>> feeds = new HashMap<>();
        int period = Fluids.LAVA.getTickDelay(level);
        stone.forEach((pos, time) -> {
            if (time.isEmpty() || !released.contains(new ChunkPos(pos).toLong())) return;
            boolean water = false;
            Set<BlockPos> lava = new HashSet<>();
            for (Direction dir : Direction.Plane.HORIZONTAL) {
                BlockPos next = pos.relative(dir);
                if (!level.hasChunkAt(next)) continue;
                var fluid = level.getFluidState(next);
                if (fluid.is(Fluids.WATER)) water = true;
                if (fluid.is(Fluids.LAVA) && fluid.isSource()) lava.add(next);
            }
            if (!water || lava.isEmpty()) return;
            sources.put(pos, lava);
            for (BlockPos src : lava) feeds.computeIfAbsent(src, k -> new HashSet<>()).add(pos);
        });
        Map<BlockPos, Set<BlockPos>> graph = new HashMap<>();
        Map<BlockPos, Integer> options = new HashMap<>();
        feeds.forEach((src, targets) -> {
            Set<BlockPos> adjacent = new HashSet<>();
            int mask = 0;
            for (BlockPos target : targets) {
                adjacent.addAll(sources.get(target));
                for (int tick : stone.get(target)) {
                    if (tick <= period) mask |= 1 << tick;
                }
            }
            adjacent.remove(src);
            graph.put(src, adjacent);
            options.put(src, mask);
        });
        Map<BlockPos, Integer> assigned = new HashMap<>();
        Set<BlockPos> left = new HashSet<>(graph.keySet());
        while (!left.isEmpty()) {
            List<BlockPos> group = new ArrayList<>();
            group.add(left.iterator().next());
            left.remove(group.getFirst());
            for (int i = 0; i < group.size(); ++i) {
                for (BlockPos other : graph.get(group.get(i))) {
                    if (left.remove(other)) group.add(other);
                }
            }
            group.sort(Comparator.comparingInt((BlockPos src) -> graph.get(src).size()).reversed()
                    .thenComparing(BlockPos::compareTo));
            // Try the most constrained source first. Bound work on large or inconsistent
            // snapshots and use a greedy assignment if an exact fit is unavailable.
            int[] budget = {2048};
            if (group.size() > 256 || !assignDelays(group, graph, options, assigned, budget)) {
                for (BlockPos src : group) {
                    int available = available(src, graph, options, assigned);
                    assigned.put(src, Integer.lowestOneBit(available == 0 ? options.get(src) : available));
                }
            }
        }
        assigned.forEach((pos, bit) -> {
            if (bit != 0 && !level.getFluidTicks().hasScheduledTick(pos, Fluids.LAVA)) {
                level.scheduleTick(pos, Fluids.LAVA, Integer.numberOfTrailingZeros(bit));
            }
        });
    }

    private static int available(BlockPos src, Map<BlockPos, Set<BlockPos>> graph, Map<BlockPos, Integer> options,
                                 Map<BlockPos, Integer> assigned) {
        int result = options.get(src);
        for (BlockPos adjacent : graph.get(src)) result &= ~assigned.getOrDefault(adjacent, 0);
        return result;
    }

    private static boolean assignDelays(List<BlockPos> group, Map<BlockPos, Set<BlockPos>> graph, Map<BlockPos, Integer> options,
                                  Map<BlockPos, Integer> assigned, int[] budget) {
        if (--budget[0] < 0) return false;
        BlockPos next = null;
        int best = -1;
        for (BlockPos pos : group) {
            if (assigned.containsKey(pos)) continue;
            int choices = available(pos, graph, options, assigned);
            if (choices == 0) return false;
            if (Integer.bitCount(choices) < Integer.bitCount(best)) {
                next = pos;
                best = choices;
            }
        }
        if (next == null) return true;
        while (best != 0) {
            assigned.put(next, Integer.lowestOneBit(best));
            if (assignDelays(group, graph, options, assigned, budget)) return true;
            assigned.remove(next);
            best &= best - 1;
        }
        return false;
    }

    private final Map<Long, Integer> cycleEdges = new HashMap<>();

    int rememberCycle(MachineRegions cycle, Map<BlockPos, BlockState> sameObservers) {
        sameObservers.forEach((pos, state) -> {
            int delay = cycle.edgeDelay(pos, state);
            if (delay != 0) cycleEdges.put(pos.asLong(), delay);
        });
        return cycleEdges.size();
    }

    int edgeDelay(BlockPos pos, BlockState state) {
        Integer delay = edges.get(pos.asLong());
        if (delay != null) {
            return delay;
        }
        if (state.is(Blocks.OBSERVER) && batches.getOrDefault(SectionPos.of(pos).asLong(), 0) < 2) {
            return cycleEdges.getOrDefault(pos.asLong(), 0);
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
        // Servux may finish before the lava cycle. A partial sample leaves some
        // sources without a first tick, permanently reducing the running machine.
        // Count sandbox ticks so a stalled network cannot hold a machine forever.
        waitingTicks++;
        Set<Long> released = new HashSet<>();
        groups.removeIf(group -> {
            for (long key : group) {
                if (waitingTicks <= OBSERVATION_TICKS && formingStone.contains(key)) return false;
                if (asking != null && !asking.toldRound(ChunkPos.getX(key), ChunkPos.getZ(key))) {
                    return false;
                }
            }
            io.github.kelemiao.oleland.OlelandClient.LOGGER.info(
                    "Sandbox: releasing {} machine chunks after {} server ticks, Servux present={}, stone window={}",
                    group.size(), waitingTicks, asking != null, group.stream().anyMatch(formingStone::contains));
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
