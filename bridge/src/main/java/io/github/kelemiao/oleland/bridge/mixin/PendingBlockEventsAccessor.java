package io.github.kelemiao.oleland.bridge.mixin;

import it.unimi.dsi.fastutil.objects.ObjectLinkedOpenHashSet;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockEventData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ServerLevel.class)
public interface PendingBlockEventsAccessor {
    @Accessor("blockEvents")
    ObjectLinkedOpenHashSet<BlockEventData> olelandBridge$pendingEvents();
}
