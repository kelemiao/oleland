package io.github.kelemiao.oleland.sandbox;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;

import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The game tick at which the client last saw each block change. Redstone components carry no
 * scheduled-tick queue in what a server sends to a client, so when a sandbox takes over a running
 * machine the time left before a pending repeater, comparator, observer or dispenser tick is
 * estimated from when its state (or a neighbour feeding it) last changed.
 *
 * <p>Only a bounded recent window is kept. Entries older than any scheduled tick delay cannot help
 * and are discarded.
 */
public final class RecentBlockChanges {
    /** The longest vanilla redstone wake delay is thirty ticks; keep ample history and prune later. */
    private static final int RETAIN_TICKS = 200;
    private static final int PRUNE_EVERY = 4096;
    private static final int PRUNE_HARD_AT = 262144;

    private static final Map<Long, Long> WHEN = new ConcurrentHashMap<>();
    private static volatile Level recordedLevel;
    private static int puts;
    private static Iterator<Map.Entry<Long, Long>> sweep;

    private RecentBlockChanges() {
    }

    // A stale iterator can retain the old table and skip pruning in the next world.
    static void changeLevel(Level level) {
        if (level == recordedLevel) return;
        WHEN.clear();
        recordedLevel = level;
        puts = 0;
        sweep = null;
    }

    /** Called on the client thread before the screen's block changes. */
    public static void record(Level level, BlockPos pos) {
        if (level != recordedLevel) changeLevel(level);
        long now = level.getGameTime();
        WHEN.put(pos.asLong(), now);
        if (++puts >= PRUNE_EVERY) {
            puts = 0;
            if (WHEN.size() > PRUNE_HARD_AT) {
                WHEN.clear();
                sweep = null;
            } else {
                sweep = pruneSome(now, sweep, 2048);
            }
        }
    }

    private static Iterator<Map.Entry<Long, Long>> pruneSome(
            long now, Iterator<Map.Entry<Long, Long>> iterator, int budget) {
        long before = now - RETAIN_TICKS;
        if (iterator == null || !iterator.hasNext()) {
            iterator = WHEN.entrySet().iterator();
        }
        for (int checked = 0; checked < budget && iterator.hasNext(); checked++) {
            Map.Entry<Long, Long> entry = iterator.next();
            if (entry.getValue() < before) {
                iterator.remove();
            }
        }
        return iterator;
    }

    /** Take a one-time cut of recent activity on the client thread, before changing worlds. */
    static void forEachRecent(Level level, long frameTime, java.util.function.Consumer<BlockPos> action) {
        if (recordedLevel != level) return;
        WHEN.forEach((key, tick) -> {
            if (tick >= frameTime - 12 && tick <= frameTime) action.accept(BlockPos.of(key));
        });
    }

    /** The tick the block last changed, or {@code Long.MIN_VALUE} when it is not known. */
    public static long at(BlockPos pos) {
        Long when = WHEN.get(pos.asLong());
        return when == null ? Long.MIN_VALUE : when;
    }

    /** The latest known change at the block or any of its six neighbours. */
    public static long latestAround(BlockPos pos) {
        long latest = at(pos);
        for (Direction direction : Direction.values()) {
            long when = at(pos.relative(direction));
            if (when > latest) {
                latest = when;
            }
        }
        return latest;
    }
}
