package io.github.kelemiao.oleland.sandbox;

import io.github.kelemiao.oleland.OlelandClient;
import io.github.kelemiao.oleland.mixin.session.SectionOcclusionGraphAccessor;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher.RenderSection;
import net.minecraft.world.phys.Vec3;

import java.util.concurrent.Future;

/**
 * Keeps the picture that is on the screen while another world is made ready behind it.
 *
 * <p>The client draws every frame, but {@code Minecraft.runTick} hands a frame to the screen in one
 * place only, and that call is left out while a hold is on. Nothing of the loading shows: the last
 * picture of the old world stays until a frame of the new one is drawn in full, see {@link #awaitView()}.
 * Whoever is at the computer gets no hold on the player meanwhile, so the picture goes on exactly
 * where it stopped.
 *
 * <p>A hold that lasts longer than {@link #LIMIT_NANOS} is given up instead: the loading screens are
 * then shown as vanilla shows them, rather than a picture that no longer changes.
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
    /**
     * How long the picture may wait for a frame that is drawn in full. A section that never gets a mesh,
     * because the chunks around it are not there, is not worth waiting for beyond this.
     */
    private static final long VIEW_LIMIT_NANOS = 1_500_000_000L;

    private static boolean holding;
    private static boolean gaveUp;
    /** Set when the world on screen is as it should be, and the picture is to be let go with the next frame drawn in full, see {@link #awaitView()}. */
    private static boolean awaitingView;
    private static long awaitingSinceNanos;
    /** Set while frames are drawn that do not show the world, see {@link #withoutTheWorld(boolean)}. */
    private static boolean withoutWorld;
    private static long beganNanos;
    private static long endedNanos;
    private static long withheld;
    /** Where the camera was in the frame that let the last picture go, see {@link #withhold()}. */
    private static Vec3 revealedEye;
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
        beganNanos = System.nanoTime();
        withheld = 0;
    }

    public static boolean holding() {
        return holding;
    }

    /**
     * Asks for the picture to be let go with the next frame that is drawn in full: every section in
     * view has its mesh, and nothing is left to compile or to upload. The frames the client draws
     * before that are not shown.
     */
    public static void awaitView() {
        awaitingView = true;
        awaitingSinceNanos = System.nanoTime();
    }

    /**
     * Whether the frames drawn from now on show the world. While they do not, nothing says whether the
     * picture on the screen is complete, so the hold goes on whatever the renderer has left.
     *
     * @param without whether the frames drawn from now on leave the world out
     */
    public static void withoutTheWorld(boolean without) {
        withoutWorld = without;
    }

    /**
     * Asks for each frame the client has drawn: whether it is to be shown. The time between two frames
     * that are shown is kept, as the measure of how long the picture stood still.
     */
    public static boolean withhold() {
        long now = System.nanoTime();
        if (holding) {
            if (now - beganNanos < LIMIT_NANOS) {
                if (awaitingView && !withoutWorld && drawnInFull(now)) {
                    revealedEye = Minecraft.getInstance().gameRenderer.getMainCamera().position();
                    end(now);
                } else {
                    withheld++;
                    return true;
                }
            } else {
                OlelandClient.LOGGER.warn("The picture was kept for {} ms; the loading is shown from here on",
                        (now - beganNanos) / 1_000_000L);
                gaveUp = true;
                end(now);
            }
        }
        if (now > lastPresentNanos) {
            longestGapNanos = Math.max(longestGapNanos, now - lastPresentNanos);
        }
        lastPresentNanos = now;
        return false;
    }

    /**
     * Whether the frame that was just drawn shows the whole of the world on screen, and nothing of it
     * is about to be drawn again.
     *
     * <p>What can be seen has to be worked out for good first, and put into the list of what is drawn.
     * While the renderer is at it in the background, sections are left out of the picture; and what it
     * comes to only reaches the list a frame later, the sections that are to be drawn again only then
     * put in the queue. A section that is in view and has no mesh, and will get one, is a hole; one
     * whose chunks around it are missing stays as it is, and is what the player saw before as well. A
     * section that is to be drawn again and still has its old mesh shows something that is no longer so.
     * Once the wait is longer than {@link #VIEW_LIMIT_NANOS}, the picture is let go as it is, and it is
     * said what was missing.
     */
    private static boolean drawnInFull(long now) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) {
            return false;
        }
        LevelRenderer renderer = mc.levelRenderer;
        SectionRenderDispatcher dispatcher = renderer.getSectionRenderDispatcher();
        SectionOcclusionGraphAccessor sight = (SectionOcclusionGraphAccessor) renderer.getSectionOcclusionGraph();
        Future<?> workingOut = sight.oleland$fullUpdateTask();
        boolean seeingAnew = sight.oleland$needsFullUpdate() || sight.oleland$needsFrustumUpdate().get()
                || workingOut != null && !workingOut.isDone();
        boolean drawing = !dispatcher.isQueueEmpty() || dispatcher.getToUpload() > 0;
        int undrawn = 0;
        int outdated = 0;
        for (RenderSection section : renderer.getVisibleSections()) {
            if (section.isDirty()) {
                if (section.getSectionMesh() == CompiledSectionMesh.UNCOMPILED) {
                    undrawn++;
                } else {
                    outdated++;
                }
            }
        }
        if (!seeingAnew && !drawing && undrawn == 0 && outdated == 0) {
            return true;
        }
        if (now - awaitingSinceNanos >= VIEW_LIMIT_NANOS) {
            OlelandClient.LOGGER.info("The picture is let go {} ms after the world was on the screen's way, with {} sections in view not drawn,"
                    + " {} to draw again, {} left to compile and {} to upload{}", (now - awaitingSinceNanos) / 1_000_000L, undrawn, outdated,
                    dispatcher.getCompileQueueSize(), dispatcher.getToUpload(),
                    seeingAnew ? ", and the renderer still working out what can be seen" : "");
            return true;
        }
        return false;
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

    /** Once per client tick: keeps input away from the player while a picture is kept. */
    public static void tick() {
        if (holding) {
            // Keys that are down would go on moving the player behind a picture that does not change.
            KeyMapping.releaseAll();
        }
    }

    /** Whether the last hold was given up, see {@link #LIMIT_NANOS}. */
    public static boolean gaveUp() {
        return gaveUp;
    }

    /** How long the hold going on has lasted, or the last one did, in milliseconds. */
    public static long heldMillis() {
        return ((holding ? System.nanoTime() : endedNanos) - beganNanos) / 1_000_000L;
    }

    /** Frames the client drew during the last hold that were not shown. */
    public static long withheldFrames() {
        return withheld;
    }

    /**
     * Where the camera was in the frame that let the last picture go, which is the first frame that was
     * shown of the world that had been on its way; {@code null} if no picture was let go that way yet.
     * For the self-test, which otherwise would read the camera only at the end of a tick: by then the
     * world has gone on, and a player who was in the air on the picture has come down a little.
     */
    public static Vec3 revealedEye() {
        return revealedEye;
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
