package io.github.kelemiao.oleland.sandbox;

import io.github.kelemiao.oleland.OlelandClient;
import io.github.kelemiao.oleland.snapshot.WorldSnapshot;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

/**
 * What the rest of the mod talks to: opens the sandbox around the player and closes it again.
 *
 * <p>Closing is only requested here and carried out at the end of the client tick, because it may be
 * requested from inside packet handling, where the world must not be taken apart. The state is
 * IDLE → OPENING → ACTIVE → RETURNING → IDLE. While OPENING the last picture of the real world stays
 * on the screen; the sandbox becomes ACTIVE when it has taken the picture's place. Whatever goes wrong
 * while opening ends in IDLE with the real world as it was. An entry asked for while the body is in
 * mid-air waits, outside of these states, until the body can be left to the server. Derived from
 * Simulatica's {@code WorkshopManager} (MIT, Copyright (c) 2026 Ryan100C); the waiting entry and the
 * kept picture are Oleland's own.
 */
public final class SandboxManager {
    public enum State {
        IDLE,
        OPENING,
        ACTIVE,
        RETURNING
    }

    /** How far from the player, in chunks, the sandbox reaches when nothing else is asked for. */
    public static final int DEFAULT_RADIUS_CHUNKS = 4;
    private static final int MAX_RADIUS_CHUNKS = 16;
    /** How long the sandbox may take from being asked for to being on the screen. */
    private static final long OPEN_TIMEOUT_NANOS = 60_000_000_000L;

    private static State state = State.IDLE;
    private static boolean returnRequested;
    /** Asked for while the body could not be left standing where it was; opened once it can, see {@link #tick()}. */
    private static boolean enterWanted;
    private static int wantedRadius;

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

    /** The open session, or {@code null}. While opening, it exists although the player is not in it yet. */
    public static SandboxSession session() {
        return SandboxSession.current();
    }

    /**
     * Opens the sandbox around the player, with the given reach in chunks.
     *
     * @return whether the sandbox is on its way in; if not, the player has been told why. It is on the
     *         screen from the next tick on at the earliest, see {@link #tick()}. A body in mid-air cannot
     *         be left to the real server, see {@link SandboxSession#bodyMayStandStill}: then the sandbox
     *         is opened by {@link #tick()} as soon as it can, unless {@link #cancelEntry()} is called first
     */
    public static boolean enter(int radiusChunks) {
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
            wantedRadius = radiusChunks;
            return false;
        }

        SandboxSession.clearFailure();
        state = State.OPENING;
        try {
            int radius = Mth.clamp(radiusChunks, 0, MAX_RADIUS_CHUNKS);
            WorldSnapshot snapshot = WorldSnapshot.capture(mc.level, mc.player.blockPosition(), radius);
            SandboxSession.open(snapshot);
        } catch (RuntimeException | Error failure) {
            SandboxSession.fail(failure);
        }

        if (!SandboxSession.isActive()) {
            state = State.IDLE;
            Throwable failure = SandboxSession.lastFailure();
            OlelandClient.LOGGER.error("Could not open the sandbox", failure == null ? new IllegalStateException("unknown reason") : failure);
            feedback("oleland.message.enter_failed", failure == null ? "unknown reason" : failure.getMessage());
            return false;
        }
        // On its way in. The picture of the real world stays on the screen until the sandbox is complete,
        // which {@link #tick()} sees to.
        return true;
    }

    /** Closes the sandbox at the end of the current client tick and shows the real world again. */
    public static void requestReturn() {
        if (state == State.ACTIVE || state == State.OPENING) {
            returnRequested = true;
        }
    }

    /** Call once per client tick. */
    public static void tick() {
        // Must run whether or not a return is pending: it is what keeps the real connection alive.
        SandboxSession.tick();

        if (state == State.OPENING) {
            SandboxSession session = SandboxSession.current();
            if (session != null && session.reveal(Minecraft.getInstance())) {
                state = State.ACTIVE;
                long millis = (System.nanoTime() - session.openedNanos()) / 1_000_000L;
                int radius = session.snapshot().radiusChunks();
                OlelandClient.LOGGER.info("Sandbox opened in {} ms: {} chunks within {} chunks of the player, {} not received; "
                        + "the picture was kept for the last {} ms", millis, session.snapshot().chunkCount(), radius,
                        session.snapshot().missingChunkCount(), FrameHold.heldMillis());
            } else if (session != null && System.nanoTime() - session.openedNanos() > OPEN_TIMEOUT_NANOS) {
                SandboxSession.fail(new IllegalStateException("The sandbox was not on the screen after "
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
                enter(wantedRadius);
            }
        }

        if (!returnRequested || (state != State.ACTIVE && state != State.OPENING)) {
            return;
        }
        returnRequested = false;
        SandboxSession session = SandboxSession.current();
        if (session == null) {
            state = State.IDLE;
            return;
        }

        SandboxSession.clearFailure();
        state = State.RETURNING;
        try {
            session.returnToRemote();
        } catch (RuntimeException failure) {
            SandboxSession.fail(failure);
        }
        if (SandboxSession.isActive()) {
            // Leaving failed and the sandbox is still there to be left later.
            state = State.ACTIVE;
            Throwable failure = SandboxSession.lastFailure();
            OlelandClient.LOGGER.error("Could not leave the sandbox", failure == null ? new IllegalStateException("unknown reason") : failure);
            feedback("oleland.message.return_failed", failure == null ? "unknown reason" : failure.getMessage());
        } else {
            state = State.IDLE;
        }
    }

    private static void feedback(String key, Object... args) {
        SandboxSession.notifyLocal(Component.translatable(key, args));
    }
}
