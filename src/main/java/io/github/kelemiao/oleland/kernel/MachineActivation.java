package io.github.kelemiao.oleland.kernel;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

import java.util.ArrayList;
import java.util.Set;
import java.util.function.LongPredicate;

/**
 * Build once from the captured footprint. A connected machine is admitted at
 * one server tick boundary. This index never loads terrain or simulates blocks.
 * The immutable chunk index is published with the session. The client can extend
 * a group's observation window. Only the server advances the release epoch.
 */
public final class MachineActivation {
    private static final int REPEATER_WINDOW = 8;
    public static final int STONE_WINDOW = 30;

    private static final class Group {
        final LongArrayList chunks = new LongArrayList();
        volatile boolean stone;
        int releaseEpoch;
    }

    private final Long2ObjectOpenHashMap<Group> byChunk;
    private final ArrayList<Group> pending = new ArrayList<>();
    private int age;
    private volatile int committed;
    private volatile int heldCount;

    public MachineActivation(Set<Long> footprint) {
        heldCount = footprint.size();
        byChunk = new Long2ObjectOpenHashMap<>(heldCount);
        if (heldCount == 0) return;
        LongOpenHashSet unseen = new LongOpenHashSet(footprint);
        for (long seed : footprint) {
            if (!unseen.remove(seed)) continue;
            Group group = new Group();
            pending.add(group);
            group.chunks.add(seed);
            for (int i = 0; i < group.chunks.size(); i++) {
                long key = group.chunks.getLong(i);
                byChunk.put(key, group);
                for (int dz = -1; dz <= 1; dz++) {
                    for (int dx = -1; dx <= 1; dx++) {
                        long next = shift(key, dx, dz);
                        if (unseen.remove(next)) group.chunks.add(next);
                    }
                }
            }
        }
    }

    private static long shift(long key, int dx, int dz) {
        return Integer.toUnsignedLong((int)key + dx) | ((long)((int)(key >>> 32) + dz) << 32);
    }

    public boolean contains(long key) { return byChunk.containsKey(key); }
    public int heldCount() { return heldCount; }

    public boolean holds(long key) {
        if (heldCount == 0) return false;
        int visible = committed;
        Group group = byChunk.get(key);
        return group != null && (group.releaseEpoch == 0 || group.releaseEpoch > visible);
    }

    public void stoneFormed(long key) {
        Group group = byChunk.get(key);
        if (group != null) group.stone = true;
    }

    /** Include the entire nearby circuit plus the one-chunk Servux halo. */
    public Set<Long> dependencies(long centre) {
        if (byChunk.isEmpty()) return Set.of();
        var nearby = new java.util.HashSet<Group>();
        for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
            Group group = byChunk.get(shift(centre, dx, dz));
            if (group != null) nearby.add(group);
        }
        var result = new LongOpenHashSet();
        for (Group group : nearby) for (int i = 0; i < group.chunks.size(); i++) {
            long key = group.chunks.getLong(i);
            for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++)
                result.add(shift(key, dx, dz));
        }
        return result;
    }

    /** No partial release for an incomplete circuit. Return the exact batch once. */
    public Set<Long> advance(LongPredicate completeAround) {
        if (pending.isEmpty() || ++age <= REPEATER_WINDOW) return Set.of();
        LongOpenHashSet released = null;
        for (int i = pending.size() - 1; i >= 0; i--) {
            Group group = pending.get(i);
            if (age <= STONE_WINDOW && group.stone) continue;
            int n = group.chunks.size();
            int j = 0;
            while (j < n && completeAround.test(group.chunks.getLong(j))) j++;
            if (j != n || (age <= STONE_WINDOW && group.stone)) continue;
            if (released == null) released = new LongOpenHashSet(n);
            released.addAll(group.chunks);
            group.releaseEpoch = age;
            pending.remove(i);
        }
        if (released == null) return Set.of();
        committed = age;
        heldCount -= released.size();
        return released;
    }
}
