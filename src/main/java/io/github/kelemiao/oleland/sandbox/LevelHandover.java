package io.github.kelemiao.oleland.sandbox;

import io.github.kelemiao.oleland.OlelandClient;
import io.github.kelemiao.oleland.mixin.session.LevelRendererAccessor;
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
    /** Sections of the real world that changed while the sandbox was on the screen. */
    private static final LongSet changedInBackground = new LongOpenHashSet();
    /** Sections that were drawn again from the sandbox's blocks. */
    private static final LongSet changedInSandbox = new LongOpenHashSet();
    /** Sections that waited to be drawn again when their world went off the screen, see {@link #adopt}. */
    private static final LongSet waiting = new LongOpenHashSet();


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
    }

    /** The handover is over, however it went: the renderer is vanilla's again. */
    static void done() {
        underWay = false;
        adopting = false;
        arriving = false;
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

    private static void adopt(LevelRenderer renderer, ClientLevel level) {
        SandboxSession session = SandboxSession.current();
        if (session != null) {
            OlelandClient.LOGGER.info("Sandbox: the other world has taken the renderer's after {} ms",
                    (System.nanoTime() - session.openedNanos()) / 1_000_000L);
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
        ViewArea viewArea = ((LevelRendererAccessor) renderer).oleland$viewArea();
        if (viewArea == null) {
            return;
        }
        ((ViewAreaAccessor) viewArea).oleland$level(level);
        // What can be seen through the sections is worked out anew. It comes out the same, but that is
        // for the renderer to find out.
        renderer.getSectionOcclusionGraph().invalidate();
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
            // The real world is there in full: what differs from the sandbox can be drawn again at once.
            drawAgain(viewArea, LevelHandover::differsFromReal, true);
        }
    }

    /** The sandbox is on the screen with all of its chunks: what waited can be drawn again now. */
    static void sandboxShown(LevelRenderer renderer) {
        arriving = false;
        ViewArea viewArea = ((LevelRendererAccessor) renderer).oleland$viewArea();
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
        if (!SandboxSession.isActive()) {
            return true;
        }
        if (SandboxSession.inRemoteScope()) {
            // Changed in the real world, which is not on the screen. Drawing it again now would make the
            // section from the sandbox's blocks, which is what it shows already.
            holdApart(changedInBackground, x, y, z);
            return false;
        }
        if (arriving) {
            // The sandbox's chunks are arriving; what they bring is what was drawn before.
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
        return changedInBackground.size() >= MOST_HELD_APART || changedInSandbox.size() >= MOST_HELD_APART
                || changedInBackground.contains(section) || changedInSandbox.contains(section) || waiting.contains(section);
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
