package io.github.kelemiao.oleland.sandbox;

import io.github.kelemiao.oleland.OlelandClient;
import io.github.kelemiao.oleland.timestop.TimeStopEffect;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/**
 * What the rest of the mod talks to: opens the sandbox around the player and closes it again.
 *
 * <p>Closing is only requested here and carried out at the end of the client tick, because it may be
 * requested from inside packet handling, where the player must not be moved about. The state is
 * IDLE → OPENING → ACTIVE → RETURNING → IDLE. While OPENING the game goes on: the player plays the real
 * world until the sandbox is in charge. Whatever goes wrong while opening ends in IDLE with the real
 * world as it was. An entry asked for while the body is in mid-air waits, outside of these states, until
 * the body can be left to the server. Derived from Simulatica's {@code WorkshopManager} (MIT, Copyright
 * (c) 2026 Ryan100C); the waiting entry is Oleland's own.
 */
public final class SandboxManager {
    public enum State {
        IDLE,
        OPENING,
        ACTIVE,
        RETURNING
    }

    /**
     * How long the sandbox may take from being asked for to being in charge. The first time, the classes
     * of a world and a server still have to be loaded.
     */
    private static final long OPEN_TIMEOUT_NANOS = 60_000_000_000L;

    private static State state = State.IDLE;
    private static boolean returnRequested;
    /** Asked for while the body could not be left standing where it was; opened once it can, see {@link #tick()}. */
    private static boolean enterWanted;

    private SandboxManager() {
    }

    public static State state() {
        return state;
    }

    /** Whether the player is in the sandbox, or on the way in or out. */
    public static boolean isActive() {
        return state != State.IDLE;
    }

    /** Whether an entry is waiting for the body to be somewhere the real server lets it stand. */
    public static boolean isEntryWaiting() {
        return enterWanted;
    }

    /** Gives up an entry that waits for that, and tells the player: whether there was one. */
    public static boolean cancelEntry() {
        if (!enterWanted) {
            return false;
        }
        enterWanted = false;
        feedback("oleland.message.entry_cancelled");
        return true;
    }

    /** The open session, or {@code null}. While opening, it exists although the sandbox is not in charge yet. */
    public static SandboxSession session() {
        return SandboxSession.current();
    }

    /**
     * Opens the sandbox around the player, of every chunk the client has around them, see
     * {@code SandboxSession.beginTakeIn}.
     *
     * @return whether the sandbox is on its way in; if not, the player has been told why. The game goes
     *         on meanwhile, and the sandbox is in charge from the end of a tick on, see {@link #tick()}. A
     *         body in mid-air cannot be left to the real server, see {@link SandboxSession#bodyMayStandStill}:
     *         then the sandbox is opened by {@link #tick()} as soon as it can, unless {@link #cancelEntry()}
     *         is called first
     */
    public static boolean enter() {
        Minecraft mc = Minecraft.getInstance();
        if (state != State.IDLE) {
            feedback("oleland.message.already_open");
            return false;
        }
        if (mc.player == null || mc.getConnection() == null) {
            feedback("oleland.message.not_in_world");
            return false;
        }
        if (mc.hasSingleplayerServer()) {
            feedback("oleland.message.needs_remote_server");
            return false;
        }
        if (!SandboxSession.bodyMayStandStill(mc.player)) {
            if (!enterWanted) {
                feedback("oleland.message.wait_for_ground");
            }
            enterWanted = true;
            return false;
        }

        SandboxSession.clearFailure();
        // 现在就把时停后处理链预热好，接管触发时第一帧不再现场编译着色器。
        TimeStopEffect.warm(mc);
        state = State.OPENING;
        try {
            SandboxSession.open();
        } catch (RuntimeException | Error failure) {
            SandboxSession.fail(failure);
        }
        if (!SandboxSession.isActive()) {
            state = State.IDLE;
            entryFailed();
            return false;
        }
        // On its way in. The real world stays on the screen and goes on until the sandbox is in charge,
        // which tick() sees to.
        return true;
    }

    /** Closes the sandbox at the end of the current client tick and puts the player back as the body. */
    public static void requestReturn() {
        if (state == State.ACTIVE || state == State.OPENING) {
            returnRequested = true;
        }
    }

    /** Call once per client tick. */
    public static void tick() {
        // Must run whether or not a return is pending: it is what sees to servers stopping in the background.
        // A failure in driving the entry is the entry's to end, and leaving is asked for here, so that it
        // is carried out below in this same tick and not put off by what made it necessary.
        SandboxSession session = SandboxSession.current();
        try {
            SandboxSession.tick();
        } catch (RuntimeException | Error failure) {
            if (session == null || session.isReturning()) {
                throw failure;
            }
            fail("drive the sandbox", failure);
            returnRequested = true;
        }

        if (state == State.OPENING) {
            session = SandboxSession.current();
            if (session != null && session.inCharge()) {
                state = State.ACTIVE;
                // 沙盒接管、场景被“冻结”的这一刻：仿 JOJO 时停表现。
                TimeStopEffect.trigger();
            } else if (session == null) {
                state = State.IDLE;
                entryFailed();
            } else if (session.openedNanos() != 0 && System.nanoTime() - session.openedNanos() > OPEN_TIMEOUT_NANOS) {
                SandboxSession.fail(new IllegalStateException("The sandbox was not in charge after "
                        + OPEN_TIMEOUT_NANOS / 1_000_000_000L + " s"));
                returnRequested = true;
            }
        }

        if (enterWanted && state == State.IDLE) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null || mc.getConnection() == null || mc.hasSingleplayerServer()) {
                enterWanted = false;
            } else if (SandboxSession.bodyMayStandStill(mc.player)) {
                // The body has come down; the player is taken into the sandbox from here.
                enterWanted = false;
                enter();
            }
        }

        if (!returnRequested || (state != State.ACTIVE && state != State.OPENING)) {
            return;
        }
        returnRequested = false;
        session = SandboxSession.current();
        if (session == null) {
            state = State.IDLE;
            return;
        }

        // Why the entry came to nothing, if it did; leaving may put its own failure in its place.
        Throwable entryFailure = SandboxSession.lastFailure();
        boolean inCharge = session.inCharge();
        state = State.RETURNING;
        try {
            session.returnToRemote();
        } catch (RuntimeException failure) {
            SandboxSession.fail(failure);
        }
        if (SandboxSession.isActive()) {
            // Leaving failed and the sandbox is still there to be left later.
            state = inCharge ? State.ACTIVE : State.OPENING;
            Throwable failure = SandboxSession.lastFailure();
            OlelandClient.LOGGER.error("Could not leave the sandbox", failure == null ? new IllegalStateException("unknown reason") : failure);
            feedback("oleland.message.return_failed", failure == null ? "unknown reason" : failure.getMessage());
        } else {
            state = State.IDLE;
            if (!inCharge) {
                // It was given up before it ever was in charge: the player has to know why nothing happened.
                if (SandboxSession.lastFailure() == null) {
                    SandboxSession.fail(entryFailure);
                }
                entryFailed();
            } else {
                // 回到真实世界、时间重新流动：时停回落表现（音效 + 后处理 + 标题）。
                TimeStopEffect.triggerExit();
            }
        }
    }

    /**
     * The real server went away before the sandbox took over: what was being made or kept of it is given
     * up, and vanilla's disconnect goes on to take the client with it. Call on the client thread.
     */
    public static void abandonTheEntry() {
        SandboxSession session = SandboxSession.current();
        if (session == null || session.inCharge()) {
            return;
        }
        state = State.IDLE;
        enterWanted = false;
        returnRequested = false;
        SandboxSession.giveUpTheEntry();
    }

    /** Says why the sandbox could not be opened, and tells the player. */
    private static void entryFailed() {
        Throwable failure = SandboxSession.lastFailure();
        fail("open the sandbox", failure == null ? new IllegalStateException("unknown reason") : failure);
        feedback("oleland.message.enter_failed", failure == null ? "unknown reason" : failure.getMessage());
    }

    private static void fail(String what, Throwable failure) {
        SandboxSession.fail(failure);
        OlelandClient.LOGGER.error("Could not {}", what, failure);
    }

    private static void feedback(String key, Object... args) {
        SandboxSession.notifyLocal(Component.translatable(key, args));
    }
}
