package io.github.kelemiao.oleland.sandbox;

import io.github.kelemiao.oleland.snapshot.WorldSnapshot;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.status.ChunkStatus;

import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import net.minecraft.client.multiplayer.ClientLevel;
import java.lang.reflect.Method;

/** Render-only neighbours at the edge of a finite copy. No tickets or synthetic terrain. */
public final class SandboxEdges {
    private static volatile Object tracker;
    private static final long BUDGET_NANOS = 2_000_000L;
    private static final long NO_FRAME_NANOS = 125_000_000L;
    private static final int PER_FRAME = 16;
    // Only the render/client thread owns this work. Never carry a dirty slot to another world.
    private static ClientLevel workLevel;
    private static Object workTracker;
    private static Method workUpdate;
    private static final LongLinkedOpenHashSet pending = new LongLinkedOpenHashSet();
    private static long lastBatch;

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
        if (copy == null || mc.level == null) {
            clear();
            return;
        }
        if (workLevel != mc.level) clear();
        workLevel = mc.level;
        try {
            Object sodium = mc.level.getClass().getMethod("sodium$getTracker").invoke(mc.level);
            if (sodium != workTracker || workUpdate == null) {
                Method update = sodium.getClass().getDeclaredMethod("updateMerged", int.class, int.class);
                update.setAccessible(true);
                workTracker = sodium;
                workUpdate = update;
                pending.clear();
            }
            if (entering) tracker = sodium;
            copy.forEachChunkKey(key -> {
                if (edge(copy, ChunkPos.getX(key), ChunkPos.getZ(key))) pending.add(key);
            });
        } catch (NoSuchMethodException absent) {
            // With vanilla, only entering requires re-notifying missing neighbours.
            workTracker = null;
            workUpdate = null;
            if (!entering) pending.clear();
            else copy.forEachChunkKey(key -> {
                int x = ChunkPos.getX(key), z = ChunkPos.getZ(key);
                for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                    int nx = x + dx, nz = z + dz;
                    if (!copy.hasChunk(nx, nz)) pending.add(ChunkPos.asLong(nx, nz));
                }
            });
        } catch (ReflectiveOperationException | RuntimeException ex) {
            failed(ex);
        }
        lastBatch = System.nanoTime();
    }

    static void frame(Minecraft mc) {
        if (workLevel != mc.level) {
            tracker = null;
            clear();
            return;
        }
        if (pending.isEmpty()) return;
        long until = System.nanoTime() + BUDGET_NANOS;
        try {
            for (int done = 0; !pending.isEmpty() && done < PER_FRAME; done++) {
                long key = pending.removeFirstLong();
                int x = ChunkPos.getX(key), z = ChunkPos.getZ(key);
                if (workUpdate == null) mc.levelRenderer.onChunkReadyToRender(new ChunkPos(x, z));
                else workUpdate.invoke(workTracker, x, z);
                if (System.nanoTime() >= until) break;
            }
            mc.levelRenderer.needsUpdate();
        } catch (ReflectiveOperationException | RuntimeException ex) {
            failed(ex);
        } finally {
            lastBatch = System.nanoTime();
        }
    }

    static void tick(Minecraft mc) {
        if (workLevel != mc.level || !pending.isEmpty() && System.nanoTime() - lastBatch > NO_FRAME_NANOS) frame(mc);
    }

    private static void failed(Exception ex) {
        tracker = null;
        clear();
        org.slf4j.LoggerFactory.getLogger("Oleland").warn("Could not refresh sandbox render boundary", ex);
    }

    private static void clear() {
        pending.clear();
        workLevel = null;
        workTracker = null;
        workUpdate = null;
    }

    private static boolean edge(WorldSnapshot copy, int x, int z) {
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++)
            if (!copy.hasChunk(x + dx, z + dz)) return true;
        return false;
    }
}
