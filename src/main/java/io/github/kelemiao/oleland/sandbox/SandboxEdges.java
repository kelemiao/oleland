package io.github.kelemiao.oleland.sandbox;

import io.github.kelemiao.oleland.snapshot.WorldSnapshot;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.status.ChunkStatus;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.lang.reflect.Method;

/** Render-only neighbours at the edge of a finite copy. No tickets or synthetic terrain. */
public final class SandboxEdges {
    private static volatile Object tracker;

    public static boolean outside(Object source, int x, int z, int nx, int nz) {
        SandboxSession session = SandboxSession.current();
        if (session == null || !session.inCharge() || (source != null && source != tracker)) return false;
        WorldSnapshot copy = session.snapshot();
        if (copy == null || copy.hasChunk(nx, nz) || !copy.hasChunk(x, z)) return false;
        var level = Minecraft.getInstance().level;
        return level != null && level.getChunkSource().getChunk(nx, nz, ChunkStatus.FULL, false) == null;
    }

    static void refresh(Minecraft mc, WorldSnapshot copy, boolean entering) {
        tracker = null;
        if (copy == null || mc.level == null) return;
        try {
            Object sodium = mc.level.getClass().getMethod("sodium$getTracker").invoke(mc.level);
            Method update = sodium.getClass().getDeclaredMethod("updateMerged", int.class, int.class);
            update.setAccessible(true);
            if (entering) tracker = sodium;
            copy.forEachChunkKey(key -> {
                int x = ChunkPos.getX(key), z = ChunkPos.getZ(key);
                if (!edge(copy, x, z)) return;
                try {
                    update.invoke(sodium, x, z);
                } catch (ReflectiveOperationException ex) {
                    throw new IllegalStateException(ex);
                }
            });
        } catch (NoSuchMethodException absent) {
            if (entering) {
                // Adjacent copied chunks share missing neighbours; notify each boundary slot once.
                var notified = new LongOpenHashSet();
                copy.forEachChunkKey(key -> {
                    int x = ChunkPos.getX(key), z = ChunkPos.getZ(key);
                    for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                        int nx = x + dx, nz = z + dz;
                        if (!copy.hasChunk(nx, nz) && notified.add(ChunkPos.asLong(nx, nz)))
                            mc.levelRenderer.onChunkReadyToRender(new ChunkPos(nx, nz));
                    }
                });
            }
        } catch (ReflectiveOperationException | RuntimeException ex) {
            tracker = null;
            org.slf4j.LoggerFactory.getLogger("Oleland").warn("Could not refresh sandbox render boundary", ex);
        }
        mc.levelRenderer.needsUpdate();
    }

    private static boolean edge(WorldSnapshot copy, int x, int z) {
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++)
            if (!copy.hasChunk(x + dx, z + dz)) return true;
        return false;
    }
}
