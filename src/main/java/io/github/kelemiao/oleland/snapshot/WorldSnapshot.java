package io.github.kelemiao.oleland.snapshot;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A frozen copy of the chunks of a client world around a centre.
 *
 * <p>It is taken on the client thread and never changes afterwards, so the sandbox server's generation
 * workers can read it freely. Only what the client has received is in it: blocks, biomes and the block
 * entities the server has sent. Chunks that the client has not received are missing, which the sandbox
 * has as void. Heightmaps and light are not taken along: the sandbox server works them out from the
 * blocks, as it does for any chunk, see {@code SnapshotChunkGenerator}.
 */
public final class WorldSnapshot {
    /** One chunk. The sections are copies that share nothing with the client's chunk. */
    public record Chunk(LevelChunkSection[] sections, List<BlockEntityData> blockEntities) {
    }

    /** A block entity as the client knows it. The client only has the data the server chose to send. */
    public record BlockEntityData(BlockPos pos, CompoundTag tag) {
    }

    private final ResourceKey<Level> dimension;
    private final int radiusChunks;
    private final int minChunkX;
    private final int minChunkZ;
    private final int maxChunkX;
    private final int maxChunkZ;
    private final int minSectionY;
    private final Map<Long, Chunk> chunks;
    private final int missingChunks;

    private WorldSnapshot(ResourceKey<Level> dimension, int radiusChunks, int minChunkX, int minChunkZ,
                          int maxChunkX, int maxChunkZ, int minSectionY, Map<Long, Chunk> chunks, int missingChunks) {
        this.dimension = dimension;
        this.radiusChunks = radiusChunks;
        this.minChunkX = minChunkX;
        this.minChunkZ = minChunkZ;
        this.maxChunkX = maxChunkX;
        this.maxChunkZ = maxChunkZ;
        this.minSectionY = minSectionY;
        this.chunks = chunks;
        this.missingChunks = missingChunks;
    }

    /**
     * Copies the chunks within {@code radiusChunks} of {@code centre}, as far as the client has them.
     *
     * @param level        the client world, on the client thread
     * @param centre       the chunk the copy is taken around
     * @param radiusChunks how many chunks away from the centre chunk to copy
     * @return the copy, which is empty when nothing is loaded there
     */
    public static WorldSnapshot capture(ClientLevel level, ChunkPos centre, int radiusChunks) {
        if (radiusChunks < 0) {
            throw new IllegalArgumentException("radiusChunks must not be negative: " + radiusChunks);
        }

        int minChunkX = centre.x - radiusChunks;
        int minChunkZ = centre.z - radiusChunks;
        int maxChunkX = centre.x + radiusChunks;
        int maxChunkZ = centre.z + radiusChunks;

        Map<Long, Chunk> chunks = new HashMap<>();
        int missing = 0;
        for (int chunkX = minChunkX; chunkX <= maxChunkX; chunkX++) {
            for (int chunkZ = minChunkZ; chunkZ <= maxChunkZ; chunkZ++) {
                LevelChunk chunk = level.getChunkSource().getChunk(chunkX, chunkZ, ChunkStatus.FULL, false);
                if (chunk == null || chunk.isEmpty()) {
                    // Nothing is there where the client has no chunk; one that is not filled in yet does not count either.
                    missing++;
                    continue;
                }
                chunks.put(ChunkPos.asLong(chunkX, chunkZ), copyChunk(chunk, level.registryAccess()));
            }
        }

        return new WorldSnapshot(level.dimension(), radiusChunks, minChunkX, minChunkZ, maxChunkX, maxChunkZ,
                level.getMinSectionY(), Map.copyOf(chunks), missing);
    }

    private static Chunk copyChunk(LevelChunk chunk, HolderLookup.Provider registries) {
        LevelChunkSection[] source = chunk.getSections();
        LevelChunkSection[] sections = new LevelChunkSection[source.length];
        for (int i = 0; i < source.length; i++) {
            sections[i] = source[i].copy();
        }

        List<BlockEntityData> blockEntities = new ArrayList<>();
        for (BlockEntity blockEntity : chunk.getBlockEntities().values()) {
            if (blockEntity.isRemoved()) {
                continue;
            }
            BlockPos pos = blockEntity.getBlockPos();
            if (!chunk.getBlockState(pos).hasBlockEntity()) {
                continue;
            }
            blockEntities.add(new BlockEntityData(pos.immutable(), blockEntity.saveWithFullMetadata(registries)));
        }
        return new Chunk(sections, List.copyOf(blockEntities));
    }

    public ResourceKey<Level> dimension() {
        return dimension;
    }

    public int radiusChunks() {
        return radiusChunks;
    }

    public int minChunkX() {
        return minChunkX;
    }

    public int minChunkZ() {
        return minChunkZ;
    }

    public int maxChunkX() {
        return maxChunkX;
    }

    public int maxChunkZ() {
        return maxChunkZ;
    }

    public int chunkCount() {
        return chunks.size();
    }

    /** How many of the chunks within the radius the client had not received when the snapshot was taken. */
    public int missingChunkCount() {
        return missingChunks;
    }

    /** The copied chunk, or {@code null} when the client had not received that chunk. */
    public Chunk chunk(int chunkX, int chunkZ) {
        return chunks.get(ChunkPos.asLong(chunkX, chunkZ));
    }

    /** The block at {@code pos} as the client had it, or void air where the client had no chunk. */
    public BlockState getBlockState(BlockPos pos) {
        Chunk chunk = chunk(pos.getX() >> 4, pos.getZ() >> 4);
        if (chunk == null) {
            return Blocks.VOID_AIR.defaultBlockState();
        }
        int section = (pos.getY() >> 4) - minSectionY;
        if (section < 0 || section >= chunk.sections().length) {
            return Blocks.VOID_AIR.defaultBlockState();
        }
        return chunk.sections()[section].getBlockState(pos.getX() & 15, pos.getY() & 15, pos.getZ() & 15);
    }

    /**
     * Re-creates the block entity from its saved data, for a server world.
     *
     * @param state the block the entity belongs to, as it is in the world the entity is placed in
     * @return the entity, or {@code null} if its type or its data is unknown
     */
    public BlockEntity loadBlockEntity(BlockEntityData data, BlockState state, HolderLookup.Provider registries) {
        return BlockEntity.loadStatic(data.pos(), state, data.tag(), registries);
    }
}
