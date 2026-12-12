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
 * IDLE → OPENING → ACTIVE → RETURNING → IDLE. Whatever goes wrong while opening ends in IDLE with the
 * real world as it was. Derived from Simulatica's {@code WorkshopManager} (MIT, Copyright (c) 2026
 * Ryan100C).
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

    private static State state = State.IDLE;
    private static boolean returnRequested;

    private SandboxManager() {
    }

    public static State state() {
        return state;
    }

    /** Whether the player is in the sandbox, or on the way in or out. */
    public static boolean isActive() {
        return state != State.IDLE;
    }

    /** The open session, or {@code null}. While opening, it exists although the player is not in it yet. */
    public static SandboxSession session() {
        return SandboxSession.current();
    }

    /**
     * Opens the sandbox around the player, with the given reach in chunks.
     *
     * @return whether the sandbox is open; if not, the player has been told why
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

        SandboxSession.clearFailure();
        state = State.OPENING;
        long startNanos = System.nanoTime();
        try {
            int radius = Mth.clamp(radiusChunks, 0, MAX_RADIUS_CHUNKS);
            WorldSnapshot snapshot = WorldSnapshot.capture(mc.level, mc.player.blockPosition(), radius);
            SandboxSession.open(snapshot);
            if (SandboxSession.isActive()) {
                OlelandClient.LOGGER.info("Sandbox opened in {} ms: {} chunks within {} chunks of the player, {} not received",
                        (System.nanoTime() - startNanos) / 1_000_000L, snapshot.chunkCount(), radius, snapshot.missingChunkCount());
            }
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
        state = State.ACTIVE;
        return true;
    }

    /** Closes the sandbox at the end of the current client tick and shows the real world again. */
    public static void requestReturn() {
        if (state == State.ACTIVE) {
            returnRequested = true;
        }
    }

    /** Call once per client tick. */
    public static void tick() {
        // Must run whether or not a return is pending: it is what keeps the real connection alive.
        SandboxSession.tick();

        if (!returnRequested || state != State.ACTIVE) {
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
