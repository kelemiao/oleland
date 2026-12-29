package io.github.kelemiao.oleland.mixin.session;

import it.unimi.dsi.fastutil.objects.ObjectLinkedOpenHashSet;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockEventData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.List;

/**
 * The block events a server level has queued and not run yet. While the sandbox is frozen for the
 * takeover, the catch-up's writes next to a piston make it queue events for strokes the real server
 * has made already; they are dropped before the sandbox runs, see
 * {@code SandboxSession.forgetTheBlockEventsQueuedOnTheWayIn}.
 */
@Mixin(ServerLevel.class)
public interface ServerLevelAccessor {
    @Accessor("entityManager")
    net.minecraft.world.level.entity.PersistentEntitySectionManager<net.minecraft.world.entity.Entity> oleland$entityManager();

    @Accessor("entityTickList")
    net.minecraft.world.level.entity.EntityTickList oleland$entityTickList();

    @Accessor("blockEvents")
    ObjectLinkedOpenHashSet<BlockEventData> oleland$blockEvents();

    @Accessor("blockEventsToReschedule")
    List<BlockEventData> oleland$blockEventsToReschedule();
}
