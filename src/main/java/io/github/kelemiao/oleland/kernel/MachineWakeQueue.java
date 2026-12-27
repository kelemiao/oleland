package io.github.kelemiao.oleland.kernel;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * Generation threads publish positions. Only the server thread takes work.
 * A position stays reserved through inspection, including while its machine's
 * other positions are being ordered. No level lookup runs under this lock.
 */
public final class MachineWakeQueue {
    private static final class Entry {
        final BlockPos pos;
        Entry previous, next;
        long order;

        Entry(BlockPos pos) {
            this.pos = pos.immutable();
        }
    }

    private final Long2ObjectOpenHashMap<Entry> reserved = new Long2ObjectOpenHashMap<>();
    private final Long2ObjectOpenHashMap<ArrayDeque<Entry>> chunks = new Long2ObjectOpenHashMap<>();
    private Entry first, last;
    private long sequence;
    private int waiting;

    private static long chunk(BlockPos pos) {
        return ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4);
    }

    public synchronized void offer(BlockPos pos) {
        long key = pos.asLong();
        if (reserved.containsKey(key)) return;
        Entry entry = new Entry(pos);
        reserved.put(key, entry);
        append(entry);
    }

    private void append(Entry entry) {
        long key = chunk(entry.pos);
        ArrayDeque<Entry> bucket = chunks.get(key);
        if (bucket == null) {
            bucket = new ArrayDeque<>(4);
            chunks.put(key, bucket);
        }
        bucket.addLast(entry);
        entry.order = sequence++;
        entry.previous = last;
        if (last == null) first = entry;
        else last.next = entry;
        last = entry;
        waiting++;
    }

    private void unlink(Entry entry) {
        if (entry.previous == null) first = entry.next;
        else entry.previous.next = entry.next;
        if (entry.next == null) last = entry.previous;
        else entry.next.previous = entry.previous;
        entry.previous = entry.next = null;
        waiting--;
    }

    /** Snapshot once per pass so deferred positions are not retried in the same pass. */
    public synchronized int size() {
        return waiting;
    }

    public synchronized BlockPos poll() {
        Entry entry = first;
        if (entry == null) return null;
        long key = chunk(entry.pos);
        ArrayDeque<Entry> bucket = chunks.get(key);
        bucket.removeFirst();
        if (bucket.isEmpty()) chunks.remove(key);
        unlink(entry);
        return entry.pos;
    }

    /** Detach only the released chunks, then merge their FIFO order outside the lock. */
    public List<BlockPos> takeMachine(Set<Long> released) {
        var taken = new ArrayList<Entry>();
        synchronized (this) {
            for (long key : released) {
                var bucket = chunks.remove(key);
                if (bucket == null) continue;
                for (Entry entry : bucket) {
                    unlink(entry);
                    taken.add(entry);
                }
            }
        }
        taken.sort(Comparator.comparingLong(e -> e.order));
        var positions = new ArrayList<BlockPos>(taken.size());
        for (Entry entry : taken) positions.add(entry.pos);
        return positions;
    }

    /** Each polled or detached position must be deferred or completed exactly once. */
    public synchronized void defer(BlockPos pos) {
        append(reserved.get(pos.asLong()));
    }

    public synchronized void complete(BlockPos pos) {
        reserved.remove(pos.asLong());
    }
}
