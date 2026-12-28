package io.github.kelemiao.oleland.mixin.session;

import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The level a chunk map belongs to. */
@Mixin(ChunkMap.class)
public interface ChunkMapAccessor {
    @Accessor("level")
    ServerLevel oleland$level();

    /** Native tracker map, read only on the owning server thread. */
    @Accessor("entityMap")
    Int2ObjectMap<?> oleland$trackedEntities();
}
