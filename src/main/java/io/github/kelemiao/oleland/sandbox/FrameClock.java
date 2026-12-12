package io.github.kelemiao.oleland.sandbox;

/**
 * When the frames reach the screen, so that the longest pause between two of them can be told.
 *
 * <p>Nothing is held back any more: entering and leaving the sandbox go on between two frames of the
 * game. What that costs is measured here, and the self-test reads it. Used on the client thread only.
 */
public final class FrameClock {
    private static long lastPresentNanos = System.nanoTime();
    private static long longestPauseNanos;
    /** When the longest pause ended: the frame that ended it was handed over then. */
    private static long longestPauseEndedNanos;

    private FrameClock() {
    }

    /** Each time the client hands a frame to the screen. */
    public static void presented() {
        long now = System.nanoTime();
        if (now > lastPresentNanos && now - lastPresentNanos > longestPauseNanos) {
            longestPauseNanos = now - lastPresentNanos;
            longestPauseEndedNanos = now;
        }
        lastPresentNanos = now;
    }

    /** Forgets the longest pause so far; the next one counts from the frame shown last. */
    public static void mark() {
        longestPauseNanos = 0;
    }

    /** The longest the screen went without a new frame since the last {@link #mark()}, in milliseconds. */
    public static long longestPauseMillis() {
        return longestPauseNanos / 1_000_000L;
    }

    /**
     * When the longest pause ended, in nanoseconds of the same clock as {@link System#nanoTime()}; says
     * which step of the sandbox it fell in.
     */
    public static long longestPauseEndedNanos() {
        return longestPauseEndedNanos;
    }
}
