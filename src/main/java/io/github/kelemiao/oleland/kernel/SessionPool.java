package io.github.kelemiao.oleland.kernel;

import java.util.Objects;
import java.util.function.Predicate;

/**
 * Ownership of the two independent disposable session slots. One volatile immutable publication
 * gives native packet and server callbacks the same view during warm-to-active promotion.
 * Writers are normally the client boundary; compare-by-identity release also rejects stale callbacks.
 * No Minecraft handles, world I/O, thread starts or wall clock calls belong to this policy.
 */
public final class SessionPool<S, W> {
    public static final long JOIN_DELAY = 500_000_000L;
    public static final long ACTIVE_DELAY = 200_000_000L;
    public static final long RETRY_DELAY = 10_000_000_000L;
    public static final int MAX_FAILURES = 3;

    public record Snapshot<S>(S active, S warm) {}
    public enum WarmDecision { WAIT, DROP, CREATE }

    private volatile Snapshot<S> state = new Snapshot<>(null, null);
    private W source;
    private int failures;
    private long notBefore;

    public Snapshot<S> snapshot() { return state; }
    public S active() { return state.active(); }
    public S warm() { return state.warm(); }

    public S find(Predicate<? super S> matches) {
        Snapshot<S> frame = state;
        S active = frame.active();
        if (active != null && matches.test(active)) return active;
        S warm = frame.warm();
        return warm != null && matches.test(warm) ? warm : null;
    }

    public synchronized S promoteWarm(Predicate<? super S> eligible) {
        Snapshot<S> frame = state;
        if (frame.active() != null) throw new IllegalStateException("Active session already owned");
        S candidate = frame.warm();
        if (candidate == null || !eligible.test(candidate)) return null;
        state = new Snapshot<>(candidate, null);
        return candidate;
    }

    public synchronized void open(S candidate) {
        Objects.requireNonNull(candidate);
        Snapshot<S> frame = state;
        if (frame.active() != null || frame.warm() != null)
            throw new IllegalStateException("Active ownership conflict");
        state = new Snapshot<>(candidate, frame.warm());
    }

    public synchronized void publishWarm(S candidate) {
        Objects.requireNonNull(candidate);
        Snapshot<S> frame = state;
        if (frame.warm() != null || frame.active() == candidate)
            throw new IllegalStateException("Warm ownership conflict");
        state = new Snapshot<>(frame.active(), candidate);
    }

    public synchronized boolean releaseActive(S expected) {
        Snapshot<S> frame = state;
        if (expected == null || frame.active() != expected) return false;
        state = new Snapshot<>(null, frame.warm());
        return true;
    }

    public synchronized boolean releaseWarm(S expected) {
        Snapshot<S> frame = state;
        if (expected == null || frame.warm() != expected) return false;
        state = new Snapshot<>(frame.active(), null);
        return true;
    }

    public synchronized S detachWarm() {
        Snapshot<S> frame = state;
        if (frame.warm() != null) state = new Snapshot<>(frame.active(), null);
        return frame.warm();
    }

    /** One client-boundary scheduling decision. Driver executes CREATE/DROP against native handles. */
    public synchronized WarmDecision warmDecision(W observedSource, long now, boolean independent,
                                                  boolean worldReady, boolean activeReady, long activeAge,
                                                  Predicate<? super S> eligible) {
        Snapshot<S> frame = state;
        if (independent) return frame.warm() == null ? WarmDecision.WAIT : WarmDecision.DROP;
        if (source != observedSource) {
            source = observedSource;
            failures = 0;
            notBefore = now + JOIN_DELAY;
        }
        if (frame.warm() != null)
            return eligible.test(frame.warm()) ? WarmDecision.WAIT : WarmDecision.DROP;
        if (observedSource == null || !worldReady || failures >= MAX_FAILURES || now - notBefore < 0)
            return WarmDecision.WAIT;
        if (frame.active() != null && (!activeReady || activeAge < ACTIVE_DELAY))
            return WarmDecision.WAIT;
        return WarmDecision.CREATE;
    }

    /** Only the source owning the current retry budget can spend it. Zero indicates a stale report. */
    public synchronized int noteWarmFailure(W failedSource, long now) {
        if (failedSource == null || source != failedSource) return 0;
        if (failures < MAX_FAILURES) failures++;
        notBefore = now + RETRY_DELAY;
        return failures;
    }
}
