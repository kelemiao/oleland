package io.github.kelemiao.oleland.kernel;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Evidence for one embedded capture. Only scalar keys and outcomes live here, never NBT, connections
 * or worlds. The client clock identifies the observation, not the time a remote server sampled NBT.
 */
public final class InputEvidence implements AutoCloseable {
    private static final AtomicLong CAPTURES = new AtomicLong();
    public enum Terrain { CLIENT, PROJECTION }
    public record Scope(long capture, String dimension, long clientTick, Terrain terrain, int missingAtCapture) {}
    public enum Outcome {
        PENDING, BUFFERED, MISSING, NO_DATA, REMOVED, REJECTED, STORED, APPLIED, UNCHANGED, REPLAY_FAILED;

        private boolean acceptsReply() {
            return this == PENDING || this == BUFFERED || this == MISSING
                    || this == NO_DATA || this == REMOVED || this == REJECTED;
        }
    }

    public record Summary(int pending, int buffered, int missing, int noData, int removed, int rejected,
                          int stored, int applied, int unchanged, int replayFailed) {
        public int accepted() { return stored + applied + unchanged + replayFailed; }
        public int unresolved() { return pending + buffered + missing + noData + removed + rejected; }
    }

    public record Report(Scope scope, int laterChunks, int inferredBlockTicks, Summary blocks, Summary entities) {}

    /** One entry per request, shared by client timeouts and the server thread applying replies. */
    public static final class Replies<K> {
        private final ConcurrentHashMap<K, Outcome> states = new ConcurrentHashMap<>();
        private volatile boolean closed;

        public boolean request(K key) {
            if (closed || states.putIfAbsent(key, Outcome.PENDING) != null) return false;
            if (!closed) return true;
            states.remove(key);
            return false;
        }

        /** Null means the position or entity was never requested in this capture. */
        public Outcome status(K key) { return states.get(key); }

        public boolean mayAccept(K key) {
            Outcome current = status(key);
            return current != null && current.acceptsReply();
        }

        public void missing(K key) { states.replace(key, Outcome.PENDING, Outcome.MISSING); }

        public void abandonPending() {
            states.forEach((key, state) -> {
                if (state == Outcome.PENDING) missing(key);
            });
        }

        private void update(K key, Outcome result) {
            // Never insert on a late reply, never let a timeout downgrade an accepted value.
            for (Outcome old; (old = status(key)) != null && old.acceptsReply() && old != result; )
                if (states.replace(key, old, result)) return;
        }

        public void noData(K key) { update(key, Outcome.NO_DATA); }
        public void removed(K key) { update(key, Outcome.REMOVED); }
        public void reject(K key) { update(key, Outcome.REJECTED); }
        public void buffer(K key) { update(key, Outcome.BUFFERED); }

        public void accept(K key, Outcome result) {
            if (result != Outcome.APPLIED && result != Outcome.UNCHANGED && result != Outcome.STORED)
                throw new IllegalArgumentException("Expected accepted reply");
            update(key, result);
        }

        public void replay(K key, Outcome result) {
            states.replace(key, Outcome.STORED,
                    result == Outcome.APPLIED || result == Outcome.UNCHANGED ? result : Outcome.REPLAY_FAILED);
        }

        /** Only computed on explicit diagnostic reads. No counters to maintain per packet or game tick. */
        public Summary summary() {
            int[] counts = new int[Outcome.values().length];
            states.forEachValue(Long.MAX_VALUE, state -> counts[state.ordinal()]++);
            return new Summary(counts[Outcome.PENDING.ordinal()], counts[Outcome.BUFFERED.ordinal()],
                    counts[Outcome.MISSING.ordinal()], counts[Outcome.NO_DATA.ordinal()],
                    counts[Outcome.REMOVED.ordinal()], counts[Outcome.REJECTED.ordinal()],
                    counts[Outcome.STORED.ordinal()], counts[Outcome.APPLIED.ordinal()],
                    counts[Outcome.UNCHANGED.ordinal()], counts[Outcome.REPLAY_FAILED.ordinal()]);
        }

        private void close() {
            closed = true;
            states.clear();
        }
    }

    private final Scope scope;
    private final Replies<Long> blocks = new Replies<>();
    private final Replies<Integer> entities = new Replies<>();

    public InputEvidence(String dimension, long clientTick, Terrain terrain, int missingAtCapture) {
        scope = new Scope(CAPTURES.incrementAndGet(), dimension, clientTick, terrain, missingAtCapture);
    }

    public Scope scope() { return scope; }
    public Replies<Long> blocks() { return blocks; }
    public Replies<Integer> entities() { return entities; }
    public Report report(int laterChunks, int inferredBlockTicks) {
        return new Report(scope, laterChunks, inferredBlockTicks, blocks.summary(), entities.summary());
    }

    @Override public void close() {
        blocks.close();
        entities.close();
    }
}
