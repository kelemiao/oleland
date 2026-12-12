package io.github.kelemiao.oleland.mixin.session;

import net.minecraft.client.renderer.SectionOcclusionGraph;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * What the renderer knows about what can be seen: whether it has finished working it out, see
 * {@code FrameHold}, and what is still to be worked out, see {@code LevelHandover}.
 */
@Mixin(SectionOcclusionGraph.class)
public interface SectionOcclusionGraphAccessor {
    /** The work that works it out anew, going on in the background; {@code null} before the first time. */
    @Accessor("fullUpdateTask")
    Future<?> oleland$fullUpdateTask();

    /** Whether it is still to be started. */
    @Accessor("needsFullUpdate")
    boolean oleland$needsFullUpdate();

    @Accessor("needsFullUpdate")
    void oleland$needsFullUpdate(boolean needed);

    /** Set when what was worked out is not yet put into the list of what the renderer draws. */
    @Accessor("needsFrustumUpdate")
    AtomicBoolean oleland$needsFrustumUpdate();
}
