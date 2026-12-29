package io.github.kelemiao.oleland.sandbox;

import io.github.kelemiao.oleland.OlelandClient;
import io.github.kelemiao.oleland.OlelandConfig;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import io.github.kelemiao.oleland.kernel.RollbackJournal;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundForgetLevelChunkPacket;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;

import java.util.HashMap;
import java.util.Map;

/**
 * What it takes to undo the sandbox's changes to the world on the screen.
 *
 * <p>The world is the real one while the sandbox runs in it, so every block the sandbox changes is a
 * change to that world. A chunk is taken down as it was just before the first change to it, in the
 * game's own form for sending a whole chunk, and put back that way when the player leaves: blocks,
 * heightmaps, light and block entities at once, as the client had them. Blocks are heard of before they
 * change, wherever the change comes from; light and block entities only where a block changed, for the
 * sandbox's server also speaks of them when it merely loads a chunk. Chunks the sandbox left alone are
 * never touched, so the far greater part of the world is not drawn again.
 *
 * <p>Entities the sandbox's server created are only remembered by id and removed on leaving. They never
 * share an id with one that was there, see {@code SandboxSession.takeOver}.
 *
 * <p>Used on the client thread only.
 */
final class WorldUndo {
    private final ClientPacketListener listener;
    private final ClientLevel level;
    private final RollbackJournal<Long, ClientboundLevelChunkWithLightPacket, Integer> journal = new RollbackJournal<>();
    /** Source is immutable for this rollback, even if settings change during the session. */
    private final boolean projection;
    /** How many of each kind, for the log. */
    private final Map<EntityType<?>, Integer> created = new HashMap<>();

    WorldUndo(ClientLevel level, ClientPacketListener listener) {
        this.level = level;
        this.listener = listener;
        projection = OlelandConfig.contentSource() == OlelandConfig.ContentSource.LITEMATICA;
    }

    /**
     * Calls for a chunk that is about to change. The first time it is the chunk is taken down as it is.
     */
    void chunkAboutToChange(int chunkX, int chunkZ) {
        long key = ChunkPos.asLong(chunkX, chunkZ);
        journal.observe(key, () -> {
            LevelChunk chunk = level.getChunkSource().getChunk(chunkX, chunkZ, ChunkStatus.FULL, false);
            return chunk == null ? null : new ClientboundLevelChunkWithLightPacket(chunk,
                    level.getChunkSource().getLightEngine(), null, null);
        });
    }

    /**
     * Whether a block changed in this chunk or in one next to it since the sandbox took over. Light goes
     * no further than fifteen blocks, so only such a chunk's light can be the sandbox's doing; the light
     * the sandbox's server sends for a chunk it has just loaded says nothing the real server has not said.
     */
    boolean changedAround(int chunkX, int chunkZ) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (journal.observed(ChunkPos.asLong(chunkX + dx, chunkZ + dz))) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Calls for an entity the sandbox's server created. */
    void entityAdded(int id, EntityType<?> type) {
        if (journal.own(id)) created.merge(type, 1, Integer::sum);
    }

    /** How many chunks the sandbox changed. */
    int changedChunks() {
        return journal.presentCount();
    }

    /** The keys ({@code ChunkPos.asLong}) of the chunks that changed, for exporting what changed. */
    long[] changedChunkKeys() {
        return journal.presentKeys().stream().mapToLong(Long::longValue).toArray();
    }

    /** How many entities the sandbox's server created. */
    int addedEntities() {
        return journal.ownedCount();
    }

    /** The kinds of entity the sandbox's server created, each with how many, for a message. */
    Map<EntityType<?>, Integer> createdEntities() {
        return Map.copyOf(created);
    }

    /** Chunks of which the client had none when the sandbox first changed them. */
    int missingChunks() {
        return journal.missingCount();
    }

    /** Puts the changed chunks back as they were and takes the sandbox's entities out. */
    void restore(java.util.function.BooleanSupplier owns) { restore(true,owns); }
    void restoreTerrainOnly(java.util.function.BooleanSupplier owns) { restore(false,owns); }
    private void restore(boolean entities, java.util.function.BooleanSupplier owns) {
        journal.restore((key, original) -> {
            if(!owns.getAsBoolean())return;
            if (original.isPresent()) {
                listener.handleLevelChunkWithLight(original.orElseThrow());
            } else if (projection) {
                listener.handleForgetLevelChunk(new ClientboundForgetLevelChunkPacket(
                        new ChunkPos(ChunkPos.getX(key), ChunkPos.getZ(key))));
            }
        }, ids -> { if (entities && owns.getAsBoolean()) listener.handleRemoveEntities(new ClientboundRemoveEntitiesPacket(new IntArrayList(ids))); });
    }

    /** Says what was kept, for the log. */
    @Override
    public String toString() {
        return changedChunks() + " chunks changed" + (missingChunks() == 0 ? "" : ", " + missingChunks() + " of them not loaded")
                + ", " + addedEntities() + " entities created" + (created.isEmpty() ? "" : " (" + created + ")");
    }

    /** Warns of anything that could not be undone; called once leaving is complete. */
    void reportIfIncomplete() {
        if (missingChunks() > 0) {
            OlelandClient.LOGGER.warn("The sandbox changed {} chunks of which the client had none; nothing of them was on the screen", missingChunks());
        }
    }
}
