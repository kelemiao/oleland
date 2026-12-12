package io.github.kelemiao.oleland.sandbox;

import io.github.kelemiao.oleland.OlelandClient;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;

/**
 * Keeps the picture that is on the screen while another world is made ready behind it.
 *
 * <p>The client draws every frame, but {@code Minecraft.runTick} hands a frame to the screen in one
 * place only, and that call is left out while a hold is on. Nothing of the loading shows: the last
 * picture of the old world stays until the new one can be drawn in full. Whoever is at the computer
 * gets no hold on the player meanwhile, so the picture goes on exactly where it stopped.
 *
 * <p>A hold ends on its own once the view has been complete for a few ticks, see {@link #awaitView()}.
 * One that lasts longer than {@link #LIMIT_NANOS} is given up instead: the loading screens are then
 * shown as vanilla shows them, rather than a picture that no longer changes.
 *
 * <p>All of this is used on the client thread only.
 */
public final class FrameHold {
    /**
     * How long a picture may stay unchanged before the hold is given up. The first sandbox in a game
     * takes seconds to arrive, with all the classes it loads. The window's events are not read while
     * the hold is on, and Windows takes a window for hung after five seconds without them.
     */
    private static final long LIMIT_NANOS = 4_000_000_000L;
    /** Ticks of a complete view, and nothing left to compile, before the picture is let go. */
    private static final int SETTLED_TICKS = 3;

    private static boolean holding;
    private static boolean gaveUp;
    /** Set when the hold is to end by itself, see {@link #awaitView()}. */
    private static boolean awaitingView;
    private static int settledTicks;
    private static long beganNanos;
    private static long endedNanos;
    private static long withheld;
    private static long lastPresentNanos = System.nanoTime();
    private static long longestGapNanos;

    private FrameHold() {
    }

    /** Keeps the picture from now on. Does nothing if one is kept already. */
    public static void begin() {
        if (holding) {
            return;
        }
        holding = true;
        gaveUp = false;
        awaitingView = false;
        settledTicks = 0;
        beganNanos = System.nanoTime();
        withheld = 0;
    }

    public static boolean holding() {
        return holding;
    }

    /**
     * Asks for each frame the client has drawn: whether it is to be shown. The time between two frames
     * that are shown is kept, as the measure of how long the picture stood still.
     */
    public static boolean withhold() {
        long now = System.nanoTime();
        if (holding) {
            if (now - beganNanos < LIMIT_NANOS) {
                withheld++;
                return true;
            }
            OlelandClient.LOGGER.warn("The picture was kept for {} ms; the loading is shown from here on",
                    (now - beganNanos) / 1_000_000L);
            gaveUp = true;
            end(now);
        }
        if (now > lastPresentNanos) {
            longestGapNanos = Math.max(longestGapNanos, now - lastPresentNanos);
        }
        lastPresentNanos = now;
        return false;
    }

    /** Ends the hold once the world on screen is drawn in full. Call once per client tick meanwhile. */
    public static void awaitView() {
        awaitingView = true;
        settledTicks = 0;
    }

    public static void end() {
        end(System.nanoTime());
    }

    private static void end(long now) {
        if (!holding) {
            return;
        }
        holding = false;
        awaitingView = false;
        endedNanos = now;
    }

    /** Once per client tick: keeps input away from the player, and ends a hold that waits for the view. */
    public static void tick(Minecraft mc) {
        if (!holding) {
            return;
        }
        // Keys that are down would go on moving the player behind a picture that does not change.
        KeyMapping.releaseAll();
        if (!awaitingView) {
            return;
        }
        boolean complete = mc.level != null && mc.player != null
                && mc.levelRenderer.getSectionRenderDispatcher().isQueueEmpty();
        settledTicks = complete ? settledTicks + 1 : 0;
        if (settledTicks >= SETTLED_TICKS) {
            end();
        }
    }

    /** Whether the last hold was given up, see {@link #LIMIT_NANOS}. */
    public static boolean gaveUp() {
        return gaveUp;
    }

    /** How long the last hold lasted, in milliseconds; of the one going on, so far. */
    public static long heldMillis() {
        return ((holding ? System.nanoTime() : endedNanos) - beganNanos) / 1_000_000L;
    }

    /** Frames the client drew during the last hold that were not shown. */
    public static long withheldFrames() {
        return withheld;
    }

    /** The longest the screen went without a new frame since the game started, in milliseconds. */
    public static long longestGapMillis() {
        return longestGapNanos / 1_000_000L;
    }

    /** Forgets the longest gap measured so far; the next one starts from the frame shown last. */
    public static void resetLongestGap() {
        longestGapNanos = 0;
    }
}
