package io.github.kelemiao.oleland.sandbox;

import io.github.kelemiao.oleland.snapshot.WorldSnapshot;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;

/** Server thread only. Private, nonpersistent tickets never remove vanilla or Carpet tickets. */
final class SandboxChunkTickets {
    private static final TicketType TYPE = new TicketType(TicketType.NO_TIMEOUT,
            TicketType.FLAG_LOADING | TicketType.FLAG_SIMULATION | TicketType.FLAG_KEEP_DIMENSION_ACTIVE);
    // Vanilla's forced chunk radius puts the centre at the entity-ticking level.
    private static final int RADIUS = 2;
    private LongOpenHashSet held;

    void update(ServerLevel level, WorldSnapshot snapshot, boolean enabled) {
        if (!enabled || snapshot == null) {
            if (held != null) {
                var it = held.iterator();
                while (it.hasNext()) {
                    level.getChunkSource().removeTicketWithRadius(TYPE, new ChunkPos(it.nextLong()), RADIUS);
                }
                held = null;
            }
            return;
        }
        // The session's snapshot grows monotonically. New arrivals missed during iteration
        // are picked up on the next tick. Do no traversal once the set has settled.
        if (held == null) held = new LongOpenHashSet(snapshot.chunkCount());
        if (snapshot.chunkCount() == held.size()) return;
        snapshot.forEachChunkKey(key -> {
            if (held.add(key)) level.getChunkSource().addTicketWithRadius(TYPE, new ChunkPos(key), RADIUS);
        });
    }
}
