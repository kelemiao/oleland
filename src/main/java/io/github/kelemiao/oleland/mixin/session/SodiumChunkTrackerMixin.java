package io.github.kelemiao.oleland.mixin.session;

import io.github.kelemiao.oleland.sandbox.SandboxEdges;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import net.minecraft.world.level.ChunkPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.render.chunk.map.ChunkTracker", remap = false)
abstract class SodiumChunkTrackerMixin {
    // Read only the neighbour operand. Never modify the tracker's stored block/light flags.
    @Redirect(method = "updateMerged(II)V", at = @At(value = "INVOKE", ordinal = 1,
            target = "Lit/unimi/dsi/fastutil/longs/Long2IntOpenHashMap;get(J)I"), require = 0)
    private int oleland$edge(Long2IntOpenHashMap flags, long key, int x, int z) {
        int status = flags.get(key);
        // A light update may precede terrain or survive its removal. Sodium keeps bit 2
        // in that case. Bit 1 means real terrain, which must still wait for its own light.
        return (status & 1) == 0 && SandboxEdges.outside(this, x, z, ChunkPos.getX(key), ChunkPos.getZ(key))
                ? 3 : status;
    }
}
