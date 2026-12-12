package io.github.kelemiao.oleland.sandbox;

import io.github.kelemiao.oleland.OlelandClient;
import io.github.kelemiao.oleland.mixin.session.LevelRendererAccessor;
import io.github.kelemiao.oleland.mixin.session.SectionOcclusionGraphAccessor;
import io.github.kelemiao.oleland.mixin.session.ViewAreaAccessor;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.ViewArea;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher.RenderSection;
import net.minecraft.core.SectionPos;

import java.util.function.LongPredicate;

/**
 * Lets the renderer keep what it has drawn of one world when the other comes on the screen, for as long
 * as both show the same blocks.
 *
 * <p>The renderer draws from one compiled mesh per chunk section and keeps them until they are drawn
 * again. Vanilla throws all of them away whenever another world is set, and the picture has to wait until
 * everything is compiled once more. The sandbox begins as a copy of the real world, so the meshes are
 * right for it too, and when the player goes back they are right for the real world again wherever
 * nothing has changed since. A handover points the renderer at the other world and keeps the meshes.
 *
 * <p>What has to be drawn again is kept apart, by section, from the marks the world that is not on the
 * screen makes: a change there is held until that world is back. A section drawn again while the sandbox
 * is on the screen shows the sandbox's blocks from then on, so it is held for the way back as well.
 *
 * <p>Beyond the chunks of the snapshot the sandbox has no blocks. What was drawn of the real world
 * there is the picture for as long as the sandbox is on the screen: a mark that comes for such a
 * section is let go, since drawing it again would make it from nothing.
 *
 * <p>What can be seen from where the camera is stays as it was worked out for the world that was on the
 * screen before. The sandbox shows the same blocks, so it comes to the same. Worked out anew while the
 * sandbox's chunks are still arriving, it comes to nothing, and nothing brings the sections back into
 * view once they are there. What is drawn beyond the snapshot's chunks stays as it is as well: the
 * sandbox has no blocks there, and the picture is of what was there when the player came in.
 *
 * <p>All of this is used on the client thread only.
 */
public final class LevelHandover {
    /** Up to this many changed sections are held apart; when there are more, everything is drawn again. */
    private static final int MOST_HELD_APART = 8192;

    /** A handover is under way: the renderer is not to let go of its meshes. */
    private static boolean underWay;
    /** The other world is being put where the renderer looks for blocks. */
    private static boolean adopting;
    /** The sandbox is on its way and its chunks are still arriving. What they bring was drawn before. */
    private static boolean arriving;
    /** The real world is on its way back. */
    private static boolean realWorldComing;
    /** Sections of the real world that changed while the sandbox was on the screen. */
    private static final LongSet changedInBackground = new LongOpenHashSet();
    /** Sections that were drawn again from the sandbox's blocks. */
    private static final LongSet changedInSandbox = new LongOpenHashSet();
    /** Sections that waited to be drawn again when their world went off the screen, see {@link #adopt}. */
    private static final LongSet waiting = new LongOpenHashSet();
    /**
     * Where the renderer last noted the camera when the real world went off the screen, which is where
     * it is again once the sandbox is on the screen, see {@link #sandboxShown}.
     */
    private static double keptCamX;
    private static double keptCamY;
    private static double keptCamZ;


    private LevelHandover() {
    }

    /** The real world is about to go off the screen for the sandbox. Call before the first world is set. */
    static void toSandbox() {
        underWay = true;
        arriving = true;
    }

    /** The sandbox is about to go off the screen for the real world. Call before the first world is set. */
    static void toReal() {
        arriving = false;
        realWorldComing = true;
    }

    /** The handover is over, however it went: the renderer is vanilla's again. */
    static void done() {
        underWay = false;
        adopting = false;
        arriving = false;
        realWorldComing = false;
        changedInBackground.clear();
        changedInSandbox.clear();
        waiting.clear();
    }

    /** Whether a handover is under way, see {@link #toSandbox}. */
    public static boolean underWay() {
        return underWay;
    }

    /**
     * Vanilla sets another world on the renderer. While a handover is under way the renderer keeps what
     * it has drawn, and the world is handed over here instead.
     *
     * @return whether vanilla is to go on
     */
    public static boolean settingLevel(LevelRenderer renderer, ClientLevel level) {
        if (!underWay || adopting) {
            return true;
        }
        if (level != null) {
            adopt(renderer, level);
        }
        return false;
    }

    /** Whether the other world is being put in the renderer's hands right now. */
    public static boolean isAdopting() {
        return adopting;
    }

    /** Whether the sandbox is on its way and its chunks are still arriving. */
    public static boolean isArriving() {
        return underWay && arriving;
    }

    private static void adopt(LevelRenderer renderer, ClientLevel level) {
        SandboxSession session = SandboxSession.current();
        if (session != null) {
            OlelandClient.LOGGER.info("Sandbox: the other world has taken the renderer's after {} ms",
                    (System.nanoTime() - session.openedNanos()) / 1_000_000L);
        }
        LevelRendererAccessor access = (LevelRendererAccessor) renderer;
        if (arriving) {
            keptCamX = access.oleland$prevCamX();
            keptCamY = access.oleland$prevCamY();
            keptCamZ = access.oleland$prevCamZ();
        }
        adopting = true;
        try {
            // Puts the world where the renderer looks for its level. What it then does about the meshes it
            // has is left out, see LevelRendererMixin.
            renderer.setLevel(level);
        } finally {
            adopting = false;
        }
        renderer.getSectionRenderDispatcher().setLevel(level);
        ViewArea viewArea = access.oleland$viewArea();
        if (viewArea == null) {
            return;
        }
        ((ViewAreaAccessor) viewArea).oleland$level(level);
        // What can be seen through the sections is left as it is, see the class comment.
        waiting.clear();
        for (RenderSection section : viewArea.sections) {
            if (section != null && section.isDirty() && section.getSectionMesh() != CompiledSectionMesh.UNCOMPILED) {
                // It waited to be drawn again from the other world. The mesh it has is the picture on the
                // screen; a new one made now could be made before this world's chunks are all there.
                waiting.add(section.getSectionNode());
                section.setNotDirty();
            }
        }
        if (!arriving) {
            // The light that arrived for the real world meanwhile is applied first. The renderer did not go
            // by it while the sandbox was on the screen; left to vanilla it would be applied a little per
            // frame, marking sections one frame after the other, some only after the picture is let go.
            SandboxSession.lightApplied(level);
            // The real world is there in full: what differs from the sandbox can be drawn again at once.
            drawAgain(viewArea, LevelHandover::differsFromReal, true);
        }
    }

    /** The sandbox is on the screen with all of its chunks: what waited can be drawn again now. */
    static void sandboxShown(LevelRenderer renderer) {
        arriving = false;
        // What can be seen is what was worked out for the real world, and the camera is back where it was
        // when that was done, so nothing is left to work out. Where the camera was meanwhile, until the
        // player was put where they had been, is to bring nothing about: neither working it out anew,
        // which would only come to the same, nor the note that the camera moved.
        ((SectionOcclusionGraphAccessor) renderer.getSectionOcclusionGraph()).oleland$needsFullUpdate(false);
        LevelRendererAccessor access = (LevelRendererAccessor) renderer;
        access.oleland$prevCamX(keptCamX);
        access.oleland$prevCamY(keptCamY);
        access.oleland$prevCamZ(keptCamZ);
        ViewArea viewArea = access.oleland$viewArea();
        if (viewArea != null) {
            drawAgain(viewArea, waiting::contains, true);
        }
        waiting.clear();
    }

    /**
     * A section of the world is to be drawn again. Every such mark comes through here, whichever world
     * made it.
     *
     * @param x the section's x coordinate
     * @param y the section's y coordinate
     * @param z the section's z coordinate
     * @return whether the renderer is to be told
     */
    public static boolean sectionChanged(int x, int y, int z) {
        SandboxSession session = SandboxSession.current();
        if (session == null || realWorldComing) {
            // No sandbox, or the real world is coming back: whatever made the mark is the world that is
            // about to be on the screen.
            return true;
        }
        if (SandboxSession.inRemoteScope()) {
            // Changed in the real world. The renderer is told so once the real world is back: until then
            // drawing the section again would make it from the sandbox's blocks, which is what it shows.
            holdApart(changedInBackground, x, y, z);
            return !underWay;
        }
        if (arriving) {
            // The sandbox's chunks are arriving; what they bring is what was drawn before.
            return false;
        }
        if (!session.snapshotCovers(x, z)) {
            // Beyond the snapshot the sandbox has no blocks. The picture there is the real world's as it
            // was when the player entered, and stays: drawing it again would make it from nothing.
            return false;
        }
        holdApart(changedInSandbox, x, y, z);
        return true;
    }

    private static void holdApart(LongSet sections, int x, int y, int z) {
        if (sections.size() < MOST_HELD_APART) {
            sections.add(SectionPos.asLong(x, y, z));
        }
    }

    /** Whether a section's mesh shows something else than the real world has there now. */
    private static boolean differsFromReal(long section) {
        return heldApart(section) || waiting.contains(section);
    }

    /**
     * Whether the renderer knows that a section no longer shows the real world: the real world changed
     * there while the sandbox was on the screen, or the section was drawn again from the sandbox's
     * blocks.
     */
    public static boolean heldApart(long section) {
        return changedInBackground.size() >= MOST_HELD_APART || changedInSandbox.size() >= MOST_HELD_APART
                || changedInBackground.contains(section) || changedInSandbox.contains(section);
    }

    /**
     * Marks the sections of the view area that {@code sections} picks out to be drawn again.
     *
     * @param blockEntities whether sections whose mesh lists block entities are picked out as well: the
     *                      list holds the other world's entities
     */
    private static void drawAgain(ViewArea viewArea, LongPredicate sections, boolean blockEntities) {
        for (RenderSection section : viewArea.sections) {
            if (section == null) {
                continue;
            }
            boolean listsOtherWorldsEntities = blockEntities
                    && section.getSectionMesh() instanceof CompiledSectionMesh mesh && !mesh.getRenderableBlockEntities().isEmpty();
            if (sections.test(section.getSectionNode()) || listsOtherWorldsEntities) {
                section.setDirty(true);
            }
        }
    }
}
