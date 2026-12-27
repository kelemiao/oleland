package io.github.kelemiao.oleland.kernel;

/**
 * Client-thread protocol for one sandbox slot. No clocks, world handles or callbacks live here.
 * The driver executes each action synchronously and acknowledges the two fallible operations.
 * Return requests can arrive inside packet handlers, but only a tick boundary can consume one.
 */
public final class SessionLifecycle {
    public static final long OPEN_TIMEOUT_NANOS = 60_000_000_000L;

    public enum Phase { IDLE, SPINNING, OPENING, ACTIVE, EXIT_FLIGHT, RETURNING }
    public enum Status { MISSING, PREPARING, IN_CHARGE, REPLACING_WORLD }
    public enum Action {
        NONE, START_SPIN, STOP_SPIN, OPEN, ENTRY_FAILED, ACTIVATE,
        BEGIN_FLIGHT, RETURN, TIMEOUT, REPLACE_WORLD, LOST
    }

    private Phase phase = Phase.IDLE;
    private boolean requested;

    public Phase phase() {
        return phase;
    }

    public Action begin(boolean spin) {
        if (phase != Phase.IDLE) return Action.NONE;
        phase = spin ? Phase.SPINNING : Phase.OPENING;
        return spin ? Action.START_SPIN : Action.OPEN;
    }

    public void requestReturn() {
        if (phase == Phase.ACTIVE || phase == Phase.OPENING) requested = true;
    }

    /** A disconnect before activation leaves vanilla in charge of the loading screen. */
    public void abandon() {
        requested = false;
        phase = Phase.IDLE;
    }

    public Action opened(boolean present) {
        if (present) return Action.NONE;
        abandon();
        return Action.ENTRY_FAILED;
    }

    /** Called after the session has advanced, including while the slot is idle. */
    public Action advance(Status status, long ageNanos, boolean inWorld, boolean spinRunning,
                          boolean flightArrived, boolean driveFailed) {
        if (status == Status.REPLACING_WORLD) return leave(Action.REPLACE_WORLD);
        if (driveFailed) requestReturn();
        switch (phase) {
            case SPINNING -> {
                if (!inWorld) {
                    abandon();
                    return Action.STOP_SPIN;
                }
                if (!spinRunning) {
                    phase = Phase.OPENING;
                    return Action.OPEN;
                }
            }
            case OPENING -> {
                if (status == Status.MISSING) return opened(false);
                if (status == Status.IN_CHARGE) {
                    phase = Phase.ACTIVE;
                    return Action.ACTIVATE;
                }
                if (ageNanos > OPEN_TIMEOUT_NANOS) return leave(Action.TIMEOUT);
            }
            case EXIT_FLIGHT -> {
                if (flightArrived || driveFailed) return leave(Action.RETURN);
            }
            default -> { }
        }
        return Action.NONE;
    }

    /** Second half of the same tick. Activation effects can themselves request a return. */
    public boolean returnPending() {
        return requested;
    }

    public Action drainReturn(boolean present, boolean canFly) {
        if (!requested) return Action.NONE;
        requested = false;
        if (!present) {
            abandon();
            return Action.LOST;
        }
        if (phase == Phase.ACTIVE && canFly) {
            phase = Phase.EXIT_FLIGHT;
            return Action.BEGIN_FLIGHT;
        }
        return leave(Action.RETURN);
    }

    private Action leave(Action action) {
        requested = false;
        phase = Phase.RETURNING;
        return action;
    }

    /** A failed world switch must leave the same session available for another attempt. */
    public void returned(boolean stillPresent, boolean wasInCharge) {
        if (!stillPresent) abandon();
        else phase = wasInCharge ? Phase.ACTIVE : Phase.OPENING;
    }
}
