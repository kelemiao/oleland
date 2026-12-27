package io.github.kelemiao.oleland.kernel;

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;

/**
 * Session-local gate for authoritative block data. Chunk keys use x in the low
 * word and z in the high word. The client scans terrain and handles timeouts,
 * while the sandbox server delivers replies and tests simulation eligibility.
 *
 * Each pending chunk blocks exactly nine centres. Update their counts only on
 * entry and removal, so alternating between many centres costs one primitive
 * lookup per query. All map access shares one monitor, including the transition
 * between a scan and its outstanding replies. Never call world code under it.
 */
public final class ChunkReadiness {
    // Negative while scanning: -1 minus any answers delivered before the scan finishes.
    private final Long2IntOpenHashMap pending = new Long2IntOpenHashMap();
    private final Long2IntOpenHashMap blockers = new Long2IntOpenHashMap();
    private volatile boolean empty = true;

    public synchronized void beginScan(long key) {
        if (pending.putIfAbsent(key, -1) != 0) return;
        updateCentres(key, 1);
        empty = false;
    }

    public synchronized void scanned(long key, int found) {
        int scan = pending.get(key);
        if (scan < 0 && found >= 0) setRemaining(key, found + (scan + 1));
    }

    /** The caller deduplicates replies and counts a final timeout as completion. */
    public synchronized void completed(long key, int count) {
        int left = pending.get(key);
        if (left < 0) pending.put(key, left - count);
        if (left > 0) setRemaining(key, left - count);
    }

    private void setRemaining(long key, int left) {
        if (left > 0) {
            pending.put(key, left);
            return;
        }
        pending.remove(key);
        updateCentres(key, -1);
        empty = pending.isEmpty();
    }

    private void updateCentres(long key, int delta) {
        int x = (int) key, z = (int) (key >>> 32);
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                long centre = ((long) (z + dz) << 32) | Integer.toUnsignedLong(x + dx);
                if (blockers.addTo(centre, delta) + delta == 0) blockers.remove(centre);
            }
        }
    }

    public synchronized void clear() {
        pending.clear();
        blockers.clear();
        empty = true;
    }

    public boolean ready(long key) {
        if (empty) return true;
        synchronized (this) {
            return !pending.containsKey(key);
        }
    }

    public boolean readyAround(long centre) {
        if (empty) return true;
        synchronized (this) {
            return !blockers.containsKey(centre);
        }
    }
}
