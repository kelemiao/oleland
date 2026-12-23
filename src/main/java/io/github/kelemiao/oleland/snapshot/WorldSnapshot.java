package io.github.kelemiao.oleland.snapshot;

import io.github.kelemiao.oleland.sandbox.BlockEntityDataCompat;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import net.minecraft.world.level.chunk.status.ChunkStatus;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A frozen copy of the chunks of a client world around a centre.
 *
 * <p>It is taken on the client thread. Chunks copied at capture time never change afterwards, so the
 * sandbox server's generation workers can read them freely; chunks the real server sends later after a
 * command teleports the player out of the cached area are added through {@link #addFromPacket} as
 * complete immutable copies in a concurrent map. Only what the client has received is in it: blocks,
 * biomes and the block entities the server has sent. Chunks that the client has not received are
 * missing, which the sandbox has as void. Heightmaps and light are not taken along: the sandbox server
 * works them out from the blocks, as it does for any chunk, see {@code SnapshotChunkGenerator}.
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
    /**
     * Read by the sandbox server's generation workers while the client thread may add real-server
     * terrain loaded after a command teleported the player out of the original cache. Values are
     * immutable copies and the map is concurrent, so a chunk is either absent or complete.
     */
    private final Map<Long, Chunk> chunks;
    private final int missingChunks;
    private int addedChunks;

    private WorldSnapshot(ResourceKey<Level> dimension, int radiusChunks, int minChunkX, int minChunkZ,
                          int maxChunkX, int maxChunkZ, int minSectionY, Map<Long, Chunk> chunks, int missingChunks) {
        this.dimension = dimension;
        this.radiusChunks = radiusChunks;
        this.minChunkX = minChunkX;
        this.minChunkZ = minChunkZ;
        this.maxChunkX = maxChunkX;
        this.maxChunkZ = maxChunkZ;
        this.minSectionY = minSectionY;
        this.chunks = new ConcurrentHashMap<>(chunks);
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
                level.getMinSectionY(), chunks, missing);
    }

    /**
     * A snapshot made of chunks someone else built, such as the projection of a Litematica schematic.
     *
     * @param dimension   the dimension the chunks belong to
     * @param minSectionY the section index {@code sections[0]} of every column sits at
     * @param chunks      the chunks, keyed by {@link ChunkPos#asLong(int, int)}
     * @return the snapshot, spanning the chunks it was given
     */
    public static WorldSnapshot of(ResourceKey<Level> dimension, int minSectionY, Map<Long, Chunk> chunks) {
        int minChunkX = 0;
        int minChunkZ = 0;
        int maxChunkX = 0;
        int maxChunkZ = 0;
        boolean any = false;
        for (long key : chunks.keySet()) {
            int chunkX = ChunkPos.getX(key);
            int chunkZ = ChunkPos.getZ(key);
            if (!any) {
                minChunkX = maxChunkX = chunkX;
                minChunkZ = maxChunkZ = chunkZ;
                any = true;
                continue;
            }
            minChunkX = Math.min(minChunkX, chunkX);
            maxChunkX = Math.max(maxChunkX, chunkX);
            minChunkZ = Math.min(minChunkZ, chunkZ);
            maxChunkZ = Math.max(maxChunkZ, chunkZ);
        }
        return new WorldSnapshot(dimension, 0, minChunkX, minChunkZ, maxChunkX, maxChunkZ, minSectionY, chunks, 0);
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

    /** Only captured chunks, including disjoint teleport destinations. Never fill the space between them. */
    public void forEachChunkKey(java.util.function.LongConsumer action) {
        for (long key : chunks.keySet()) action.accept(key);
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

    /** Whether the snapshot already has this chunk, copied at the key or loaded from the real server since. */
    public boolean hasChunk(int chunkX, int chunkZ) {
        return chunks.containsKey(ChunkPos.asLong(chunkX, chunkZ));
    }

    /** Every block entity position in the snapshot whose saved id is {@code id}. */
    public List<BlockPos> blockEntityPositions(String id) {
        List<BlockPos> found = new ArrayList<>();
        for (Chunk chunk : chunks.values()) {
            for (BlockEntityData saved : chunk.blockEntities()) {
                if (id.equals(saved.tag().getStringOr("id", ""))) {
                    found.add(saved.pos());
                }
            }
        }
        return found;
    }

    /** The client-known data of one block entity, or {@code null} if the snapshot does not have it. */
    public CompoundTag blockEntityTag(int chunkX, int chunkZ, BlockPos pos) {
        Chunk chunk = chunks.get(ChunkPos.asLong(chunkX, chunkZ));
        if (chunk == null) {
            return null;
        }
        if (chunk.blockEntities() instanceof BlockEntityPages pages) {
            int index = pages.index(pos);
            return index < 0 ? null : pages.get(index).tag().copy();
        }
        for (BlockEntityData saved : chunk.blockEntities()) {
            if (saved.pos().equals(pos)) {
                return saved.tag().copy();
            }
        }
        return null;
    }

    /**
     * Gives the snapshot the complete data the real server sent for a block entity. The chunk may
     * not have been generated in the sandbox yet, in which case this is the copy its generator will
     * use later. The map is concurrent and the chunk records are immutable, so generation workers
     * see either the previous complete record or this one.
     *
     * @return whether the chunk was in the snapshot
     */
    public boolean putBlockEntity(int chunkX, int chunkZ, BlockPos pos, CompoundTag tag) {
        long key = ChunkPos.asLong(chunkX, chunkZ);
        return chunks.computeIfPresent(key, (ignored, chunk) -> {
            return withBlockEntity(chunk, pos, tag);
        }) != null;
    }

    /** An immutable copy of {@code chunk} with the complete server data of one block entity. */
    public static Chunk withBlockEntity(Chunk chunk, BlockPos pos, CompoundTag tag) {
        BlockEntityData replacement = new BlockEntityData(pos.immutable(), tag.copy());
        List<BlockEntityData> current = chunk.blockEntities();
        if (current.size() >= 64) {
            var pages = current instanceof BlockEntityPages indexed ? indexed : new BlockEntityPages(current);
            int at = pages.index(pos);
            // Keep the original replace-all behaviour for noncanonical input with duplicate positions.
            if (at >= 0 && pages.unique()) return new Chunk(chunk.sections(), pages.replace(at, replacement));
        }
        List<BlockEntityData> blockEntities = new ArrayList<>(current.size() + 1);
        boolean replaced = false;
        for (BlockEntityData saved : chunk.blockEntities()) {
            if (saved.pos().equals(pos)) {
                blockEntities.add(replacement);
                replaced = true;
            } else {
                blockEntities.add(saved);
            }
        }
        if (!replaced) {
            blockEntities.add(replacement);
        }
        return new Chunk(chunk.sections(), List.copyOf(blockEntities));
    }

    /**
     * An immutable copy of {@code chunk} with several complete server block-entity records merged in,
     * in one pass. Used when every answer of a newly arrived chunk has been collected before that
     * chunk may be published.
     */
    public static Chunk withBlockEntities(Chunk chunk, Iterable<BlockEntityData> replacements) {
        Map<Long, BlockEntityData> byPosition = new HashMap<>();
        for (BlockEntityData replacement : replacements) {
            byPosition.put(replacement.pos().asLong(),
                    new BlockEntityData(replacement.pos().immutable(), replacement.tag().copy()));
        }
        if (byPosition.isEmpty()) {
            return chunk;
        }
        List<BlockEntityData> blockEntities = new ArrayList<>(chunk.blockEntities().size() + byPosition.size());
        for (BlockEntityData saved : chunk.blockEntities()) {
            BlockEntityData replacement = byPosition.remove(saved.pos().asLong());
            blockEntities.add(replacement != null ? replacement : saved);
        }
        blockEntities.addAll(byPosition.values());
        return new Chunk(chunk.sections(), List.copyOf(blockEntities));
    }

    /**
     * Copies a chunk the real server has just sent (new terrain around a command teleport) straight
     * from its packet into the snapshot. This does not depend on the client's chunk cache keeping it:
     * until the sandbox player follows the teleport, the client's view range is still around the old
     * position, so the vanilla cache ignores the new far chunks. Chunks already in the snapshot are
     * never replaced: the original terrain is kept until the sandbox is left. Call on the client thread.
     *
     * @return the copied chunk, or {@code null} if the packet is for another dimension
     */
    public Chunk addFromPacket(ClientboundLevelChunkWithLightPacket packet, ClientLevel level) {
        if (level.dimension() != dimension) {
            return null;
        }
        int chunkX = packet.getX();
        int chunkZ = packet.getZ();
        long key = ChunkPos.asLong(chunkX, chunkZ);
        Chunk existing = chunks.get(key);
        if (existing != null) {
            return existing;
        }
        Chunk copy = readFromPacket(packet, level);
        if (copy == null) {
            return null;
        }
        Chunk raced = chunks.putIfAbsent(key, copy);
        if (raced != null) {
            return raced;
        }
        synchronized (this) {
            addedChunks++;
        }
        return copy;
    }

    /**
     * Reads a chunk packet into an immutable snapshot record without publishing it. The caller can
     * keep it staged until the block-entity data of the new terrain has arrived from Servux, then
     * publish the complete record through {@link #putNewChunk}. Call on the client thread.
     */
    public Chunk readFromPacket(ClientboundLevelChunkWithLightPacket packet, ClientLevel level) {
        if (level.dimension() != dimension) {
            return null;
        }
        int chunkX = packet.getX();
        int chunkZ = packet.getZ();
        PalettedContainerFactory containers = PalettedContainerFactory.create(level.registryAccess());
        int count = level.getSectionsCount();
        LevelChunkSection[] sections = new LevelChunkSection[count];
        FriendlyByteBuf buffer = packet.getChunkData().getReadBuffer();
        int readerIndex = buffer.readerIndex();
        try {
            for (int i = 0; i < count; i++) {
                LevelChunkSection section = new LevelChunkSection(containers);
                section.read(buffer);
                sections[i] = section;
            }
        } finally {
            // Showing the same packet to the client reads the same buffer; leave it where it was.
            buffer.readerIndex(readerIndex);
        }
        List<BlockEntityData> blockEntities = new ArrayList<>();
        packet.getChunkData().getBlockEntitiesTagsConsumer(chunkX, chunkZ).accept((pos, type, tag) -> {
            if (pos != null && type != null) {
                // The chunk packet's tag is the server's update tag: it leaves out the block entity's
                // kind, which comes as a field of its own, and is empty for some block entities. Put
                // the kind back so the sandbox's own loader accepts it.
                CompoundTag copy = tag == null ? new CompoundTag() : tag.copy();
                if (!copy.contains("id")) {
                    var typeKey = BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(type);
                    if (typeKey != null) {
                        copy.putString("id", typeKey.toString());
                    }
                }
                BlockEntityDataCompat.normalize(copy);
                blockEntities.add(new BlockEntityData(pos.immutable(), copy));
            }
        });
        return new Chunk(sections, List.copyOf(blockEntities));
    }

    /**
     * Publishes a completely prepared chunk. Existing snapshot chunks are never replaced. Call on
     * the client thread.
     */
    public boolean putNewChunk(int chunkX, int chunkZ, Chunk chunk) {
        long key = ChunkPos.asLong(chunkX, chunkZ);
        if (chunks.putIfAbsent(key, chunk) != null) {
            return false;
        }
        synchronized (this) {
            addedChunks++;
        }
        return true;
    }

    /**
     * Copies a chunk the client has just loaded from the real server into the snapshot. Chunks already
     * in the snapshot are never replaced: the original terrain is kept until the sandbox is left. Call
     * on the client thread.
     *
     * @return the copied chunk, or {@code null} if the client has no filled chunk there yet
     */
    public Chunk addFromClient(ClientLevel level, int chunkX, int chunkZ) {
        if (level.dimension() != dimension) {
            return null;
        }
        long key = ChunkPos.asLong(chunkX, chunkZ);
        Chunk existing = chunks.get(key);
        if (existing != null) {
            return existing;
        }
        LevelChunk chunk = level.getChunkSource().getChunk(chunkX, chunkZ, ChunkStatus.FULL, false);
        if (chunk == null) {
            return null;
        }
        Chunk copy = copyChunk(chunk, level.registryAccess());
        Chunk raced = chunks.putIfAbsent(key, copy);
        if (raced != null) {
            return raced;
        }
        synchronized (this) {
            addedChunks++;
        }
        return copy;
    }

    /** How many chunks were copied in from real-server terrain after the snapshot was taken. */
    public synchronized int addedChunkCount() {
        return addedChunks;
    }

    /**
     * Copies real-server block states received while the sandbox is being taken in. Existing chunk
     * records are replaced, and only the touched sections are copied, so generation workers always
     * observe either the complete old record or the complete new one.
     */
    public void setBlockStates(List<BlockPos> positions, List<BlockState> states) {
        Map<Long, List<Integer>> byChunk = new HashMap<>();
        for (int i = 0; i < positions.size(); i++) {
            BlockPos pos = positions.get(i);
            byChunk.computeIfAbsent(ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4),
                    ignored -> new ArrayList<>()).add(i);
        }
        for (Map.Entry<Long, List<Integer>> entry : byChunk.entrySet()) {
            long chunkKey = entry.getKey();
            chunks.computeIfPresent(chunkKey, (ignored, chunk) -> mutatingChunk(chunk, positions, states, entry.getValue()));
        }
    }

    private Chunk mutatingChunk(Chunk chunk, List<BlockPos> positions, List<BlockState> states, List<Integer> changedIndexes) {
        LevelChunkSection[] original = chunk.sections();
        Map<Integer, PalettedContainer<BlockState>> copied = new HashMap<>();
        Map<Long, BlockState> changedStates = new HashMap<>();
        for (int index : changedIndexes) {
            BlockPos pos = positions.get(index);
            BlockState state = states.get(index);
            int sectionIndex = (pos.getY() >> 4) - minSectionY;
            if (sectionIndex < 0 || sectionIndex >= original.length) {
                continue;
            }
            int localX = pos.getX() & 15;
            int localY = pos.getY() & 15;
            int localZ = pos.getZ() & 15;
            PalettedContainer<BlockState> section = copied.get(sectionIndex);
            if (section == null) {
                if (original[sectionIndex].getBlockState(localX, localY, localZ).equals(state)) {
                    continue;
                }
                // LevelChunkSection.copy() is used by mods (notably Lithium) as an immutable copy.
                // Mutating such a copy through LevelChunkSection.setBlockState() runs live-world
                // hooks whose extra data the copy constructor did not initialize (Lithium's random
                // ticking counters threw a NullPointerException here). Change the copied palette
                // directly and build a completely new section below, which initializes every mod's
                // section state through the ordinary public constructor.
                section = original[sectionIndex].getStates().copy();
                copied.put(sectionIndex, section);
            } else if (section.get(localX, localY, localZ).equals(state)) {
                continue;
            }
            section.set(localX, localY, localZ, state);
            changedStates.put(pos.asLong(), state);
        }
        if (changedStates.isEmpty()) {
            return chunk;
        }
        LevelChunkSection[] sections = original.clone();
        for (Map.Entry<Integer, PalettedContainer<BlockState>> entry : copied.entrySet()) {
            LevelChunkSection before = original[entry.getKey()];
            sections[entry.getKey()] = new LevelChunkSection(entry.getValue(),
                    before.getBiomes().copy());
        }
        List<BlockEntityData> blockEntities = chunk.blockEntities();
        if (!blockEntities.isEmpty()) {
            List<BlockEntityData> kept = null;
            for (int i = 0; i < blockEntities.size(); i++) {
                BlockEntityData saved = blockEntities.get(i);
                BlockState now = changedStates.get(saved.pos().asLong());
                if (now != null && !now.hasBlockEntity()) {
                    if (kept == null) kept = new ArrayList<>(blockEntities.subList(0, i));
                } else if (kept != null) {
                    kept.add(saved);
                }
            }
            if (kept != null) blockEntities = List.copyOf(kept);
        }
        return new Chunk(sections, blockEntities);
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
        CompoundTag tag = data.tag().copy();
        BlockEntityDataCompat.normalize(tag, registries);
        return BlockEntity.loadStatic(data.pos(), state, tag, registries);
    }
}
