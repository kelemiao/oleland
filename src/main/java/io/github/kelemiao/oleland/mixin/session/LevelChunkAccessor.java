package io.github.kelemiao.oleland.mixin.session;

import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Re-registers a block entity's ticker after an already-loaded chunk is patched in place. */
@Mixin(LevelChunk.class)
public interface LevelChunkAccessor {
    @Invoker("updateBlockEntityTicker")
    void oleland$updateBlockEntityTicker(BlockEntity blockEntity);
}
