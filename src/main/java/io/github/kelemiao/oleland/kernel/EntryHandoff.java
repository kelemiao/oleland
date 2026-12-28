package io.github.kelemiao.oleland.kernel;

import java.util.function.BooleanSupplier;

/**
 * Single-use entry protocol. A packet only arms the handoff. The client decides at the
 * end of a tick, after draining the packet burst. No world, connection or rendering
 * reference escapes into this state. A separate simulation barrier protects refresh.
 */
public final class EntryHandoff {
    public enum ChargePhase { NONE, MOVING, SETTLED }
    public enum Gate { CHARGE, PACKETS, PISTON, COMMIT }
    private enum Phase { NEW, LOADING, ANNOUNCED, ARMED, COMMITTING, RELEASED, ABORTED }

    public static final int CHARGE_WAIT_TICKS = 80;
    private static final int PISTON_TICKS = 12;
    private static final int EXTRA_PACKET_TICKS = 4;
    private static final long QUIET_NANOS = 20_000_000L;
    private volatile Phase phase = Phase.NEW;
    private volatile int attempts;
    private volatile Throwable failure;
    private long opened, started, armed, atTick, previous, lastMoving = Long.MIN_VALUE;
    private long firstCheck, chargeWait, packetWait, pistonWait, committing;
    private Gate prior;

    public synchronized void begin(long openedAt, long now) {
        if (phase != Phase.NEW) throw new IllegalStateException("Entry already used");
        opened = openedAt;
        started = now;
        phase = Phase.LOADING;
    }

    public boolean holding() {
        return switch (phase) {
            case LOADING, ANNOUNCED, ARMED, COMMITTING -> true;
            default -> false;
        };
    }

    public boolean loading() { return phase == Phase.LOADING; }
    public int attempts() { return attempts; }
    public boolean accelerate(long now) {
        return loading() && attempts < 12 && now - started < 450_000_000L;
    }

    // Sandbox server thread. Only announce after vanilla tracks the full landing area.
    public synchronized boolean tryLanding() {
        if (!loading()) return false;
        attempts++;
        return true;
    }

    public synchronized boolean announce() {
        if (!loading() || attempts == 0) return false;
        phase = Phase.ANNOUNCED;
        return true;
    }

    public synchronized void failed(Throwable cause) {
        if (holding() && failure == null) failure = cause;
    }

    // Client thread. Early, duplicate and late acknowledgments cannot reset a deadline.
    public synchronized void acknowledge(long tick, long now) {
        if (phase != Phase.ANNOUNCED) return;
        atTick = tick;
        previous = armed = now;
        phase = Phase.ARMED;
    }

    public boolean readyToCheck(long now) {
        if (failure != null) throw new IllegalStateException("Sandbox landing failed", failure);
        if (holding() && now - started >= 20_000_000_000L)
            throw new IllegalStateException("Sandbox landing timed out after 20 s");
        return phase == Phase.ARMED;
    }

    public long waited(long tick) { return tick - atTick; }

    /** The piston probe is deliberately lazy. It may inspect dozens of moving blocks. */
    public Gate check(long tick, long now, ChargePhase charge, boolean sampling,
                      long lastPacket, long strokeUntil, BooleanSupplier complete) {
        if (!readyToCheck(now)) throw new IllegalStateException("No pending handoff");
        long elapsed = now - previous;
        if (prior == null) firstCheck = elapsed;
        else switch (prior) {
            case PACKETS -> packetWait += elapsed;
            case PISTON -> pistonWait += elapsed;
            case CHARGE -> chargeWait += elapsed;
            default -> throw new IllegalStateException("Second commit");
        }
        previous = now;
        long waited = waited(tick);
        if (charge == ChargePhase.MOVING) lastMoving = tick;
        // A missing TNT entity for one or two ticks does not prove the charge landed.
        if (sampling || (charge != ChargePhase.SETTLED && lastMoving != Long.MIN_VALUE && tick - lastMoving <= 2)) {
            if (waited >= CHARGE_WAIT_TICKS)
                throw new IllegalStateException("TNT 仍在运动，未能安全接管，请稍后重试");
            return prior = Gate.CHARGE;
        }
        if (charge != ChargePhase.SETTLED && waited < PISTON_TICKS + EXTRA_PACKET_TICKS) {
            if (lastPacket != 0 && now - lastPacket < QUIET_NANOS) return prior = Gate.PACKETS;
            if (waited < PISTON_TICKS && tick < strokeUntil && !complete.getAsBoolean())
                return prior = Gate.PISTON;
        }
        synchronized (this) {
            if (!readyToCheck(now)) throw new IllegalStateException("Entry cancelled");
            committing = now;
            phase = Phase.COMMITTING;
        }
        return prior = Gate.COMMIT;
    }

    public synchronized void release() {
        if (phase != Phase.COMMITTING) throw new IllegalStateException("Out-of-order release");
        phase = Phase.RELEASED;
    }

    public synchronized void abort() {
        if (phase != Phase.RELEASED) phase = Phase.ABORTED;
    }

    /** Charge a wait to the preceding tick's decision, never to the following one. */
    public record Timing(long prepare, long landing, long nextTick, long charge,
                         long packets, long piston, long commit) {
        public long total() { return prepare + landing + nextTick + charge + packets + piston + commit; }
        private static long ms(long nanos) { return nanos / 1_000_000L; }
        @Override public String toString() {
            return "entry ms=" + ms(total()) + " prepare=" + ms(prepare) + " landing=" + ms(landing)
                    + " nextTick=" + ms(nextTick) + " TNT=" + ms(charge) + " packets=" + ms(packets)
                    + " piston=" + ms(piston) + " commit=" + ms(commit);
        }
    }

    public Timing timing(long activated) {
        if (phase != Phase.RELEASED) throw new IllegalStateException("Incomplete handoff");
        return new Timing(started - opened, armed - started, firstCheck, chargeWait,
                packetWait, pistonWait, activated - committing);
    }
}
