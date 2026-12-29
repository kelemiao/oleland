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
import net.minecraft.core.Registry;
import net.minecraft.world.level.biome.Biome;
import java.lang.ref.WeakReference;
import java.util.Objects;
import java.util.Set;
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
    /** One immutable column. Its token and coordinates authorize later publication only in
     * the exact snapshot which performed the source capture. */
    public static final class Chunk {
        private final NativeSnapshotSection[] sections;
        private final List<BlockEntityData> blockEntities;
        private final Object source;
        private final long column;
        public Chunk(LevelChunkSection[] nativeSections,List<BlockEntityData> values) {
            this(freeze(nativeSections),List.copyOf(values),null,0);
        }
        private Chunk(NativeSnapshotSection[] sections,List<BlockEntityData> values,Object source,long column) {
            this.sections=sections;this.blockEntities=values;this.source=source;this.column=column;
        }
        private static NativeSnapshotSection[] freeze(LevelChunkSection[] input){
            NativeSnapshotSection[] result=new NativeSnapshotSection[input.length];
            for(int i=0;i<input.length;i++)result[i]=NativeSnapshotSection.capture(input[i]);
            return result;
        }
        private Chunk own(Object token,long position){return new Chunk(sections,blockEntities,token,position);}
        private Chunk changed(NativeSnapshotSection[] next,List<BlockEntityData> tags){return new Chunk(next,tags,source,column);}
        public int sectionCount(){return sections.length;}
        public NativeSnapshotSection section(int index){return sections[index];}
        public List<BlockEntityData> blockEntities(){return blockEntities;}
    }

    /** Data actually exposed by the source, never an alias to a native mutable NBT compound. */
    public record BlockEntityData(BlockPos pos, CompoundTag tag) {
        public BlockEntityData {pos=Objects.requireNonNull(pos).immutable();tag=Objects.requireNonNull(tag).copy();}
        @Override public CompoundTag tag(){return tag.copy();}
    }

    /** Projection biome values are explicit chosen defaults, not sampled remote terrain. */
    public enum Content {SOURCE_CACHE, SCHEMATIC_PROJECTION}
    private final Content content;
    private final ResourceKey<Level> dimension;
    private final WeakReference<ClientLevel> origin;
    private final Object owner=new Object();
    private final int expectedSections;
    private volatile Registry<Biome> targetBiomeRegistry;
    private final Set<ResourceKey<Biome>> verifiedBiomes=ConcurrentHashMap.newKeySet();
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

    private WorldSnapshot(ClientLevel source, Content content, int radiusChunks, int minChunkX, int minChunkZ,
                          int maxChunkX, int maxChunkZ, int minSectionY, Map<Long, Chunk> chunks, int missingChunks) {
        this.dimension = source.dimension();this.origin=new WeakReference<>(source);this.content=content;
        this.expectedSections=source.getSectionsCount();
        if(minSectionY!=source.getMinSectionY())throw new IllegalArgumentException("Snapshot vertical origin differs from its source");
        this.radiusChunks = radiusChunks;
        this.minChunkX = minChunkX;
        this.minChunkZ = minChunkZ;
        this.maxChunkX = maxChunkX;
        this.maxChunkZ = maxChunkZ;
        this.minSectionY = minSectionY;
        this.chunks = new ConcurrentHashMap<>();
        chunks.forEach((key,value)->{
            var owned=value.own(owner,key);validateColumn(key,owned);this.chunks.put(key,owned);
        });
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

        return new WorldSnapshot(level, Content.SOURCE_CACHE, radiusChunks, minChunkX, minChunkZ, maxChunkX, maxChunkZ,
                level.getMinSectionY(), chunks, missing);
    }

    /**
     * A snapshot made of chunks someone else built, such as the projection of a Litematica schematic.
     *
     * @param source      the client world the schematic was built for
     * @param minSectionY the section index {@code sections[0]} of every column sits at
     * @param chunks      the chunks, keyed by {@link ChunkPos#asLong(int, int)}
     * @return the snapshot, spanning the chunks it was given
     */
    public static WorldSnapshot of(ClientLevel source, int minSectionY, Map<Long, Chunk> chunks) {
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
        return new WorldSnapshot(source, Content.SCHEMATIC_PROJECTION, 0, minChunkX, minChunkZ, maxChunkX, maxChunkZ, minSectionY, chunks, 0);
    }

    private static Chunk copyChunk(LevelChunk chunk, HolderLookup.Provider registries) {
        NativeSnapshotSection[] sections = Chunk.freeze(chunk.getSections());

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
        return new Chunk(sections, List.copyOf(blockEntities),null,0);
    }

    public Content content(){return content;}
    private boolean ownsSource(ClientLevel level) {
        return level!=null && origin.get()==level && dimension.equals(level.dimension())
                && level.getMinSectionY()==minSectionY && level.getSectionsCount()==expectedSections;
    }
    private void validateColumn(long key,Chunk data) {
        if(data.source!=owner || data.column!=key || data.sectionCount()!=expectedSections)
            throw new IllegalArgumentException("Snapshot column belongs to a different source, coordinate, or vertical range");
        for(var row:data.blockEntities) {
            var pos=row.pos();int section=(pos.getY()>>4)-minSectionY;
            if(ChunkPos.asLong(pos.getX()>>4,pos.getZ()>>4)!=key || section<0 || section>=expectedSections)
                throw new IllegalArgumentException("Snapshot block entity lies outside its captured column");
        }
    }
    public synchronized void bindTarget(Registry<Biome> target) {
        Objects.requireNonNull(target);
        if(targetBiomeRegistry!=null && targetBiomeRegistry!=target)throw new IllegalStateException("Native snapshot already owns a different biome registry");
        if(targetBiomeRegistry==target)return;
        var keys=new java.util.HashSet<ResourceKey<Biome>>();
        for(var column:chunks.values())for(var section:column.sections)keys.addAll(section.biomeKeys());
        for(var key:keys)NativeSnapshotSection.exactBiome(target,key);
        verifiedBiomes.addAll(keys);targetBiomeRegistry=target;
    }
    private void validateNewBiomes(Chunk data) {
        var target=targetBiomeRegistry;
        if(target==null)return;
        for(var section:data.sections)for(var key:section.biomeKeys())
            if(!verifiedBiomes.contains(key)){NativeSnapshotSection.exactBiome(target,key);verifiedBiomes.add(key);}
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
                if (id.equals(saved.tag.getStringOr("id", ""))) {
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
            return index < 0 ? null : pages.get(index).tag();
        }
        for (BlockEntityData saved : chunk.blockEntities()) {
            if (saved.pos().equals(pos)) {
                return saved.tag();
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
        if(ChunkPos.asLong(pos.getX()>>4,pos.getZ()>>4)!=key || (pos.getY()>>4)<minSectionY
                || (pos.getY()>>4)>=minSectionY+expectedSections)throw new IllegalArgumentException("Block entity response outside its native source column");
        boolean[] accepted={false};
        chunks.computeIfPresent(key,(ignored,chunk)->{
            int section=(pos.getY()>>4)-minSectionY;
            BlockState nativeBlock=chunk.section(section).getBlockState(pos.getX()&15,pos.getY()&15,pos.getZ()&15);
            // A delayed answer must not reintroduce an inventory for a block no longer there.
            if(!nativeBlock.hasBlockEntity() || !nativeTypeMatches(tag,nativeBlock))return chunk;
            accepted[0]=true;
            return withBlockEntity(chunk,pos,tag);
        });
        return accepted[0];
    }

    /** An immutable copy of {@code chunk} with the complete server data of one block entity. */
    public static Chunk withBlockEntity(Chunk chunk, BlockPos pos, CompoundTag tag) {
        BlockEntityData replacement = new BlockEntityData(pos, tag);
        List<BlockEntityData> current = chunk.blockEntities();
        if (current.size() >= 64) {
            var pages = current instanceof BlockEntityPages indexed ? indexed : new BlockEntityPages(current);
            int at = pages.index(pos);
            // Keep the original replace-all behaviour for noncanonical input with duplicate positions.
            if (at >= 0 && pages.unique()) return chunk.changed(chunk.sections, pages.replace(at, replacement));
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
        return chunk.changed(chunk.sections, List.copyOf(blockEntities));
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
        if (!ownsSource(level)) {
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
        putNewChunk(chunkX,chunkZ,copy);
        return chunks.get(key);
    }

    /**
     * Reads a chunk packet into an immutable snapshot record without publishing it. The caller can
     * keep it staged until the block-entity data of the new terrain has arrived from Servux, then
     * publish the complete record through {@link #putNewChunk}. Call on the client thread.
     */
    public Chunk readFromPacket(ClientboundLevelChunkWithLightPacket packet, ClientLevel level) {
        if (!ownsSource(level)) {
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
            if(buffer.isReadable())throw new IllegalArgumentException("Native snapshot chunk has trailing section data");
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
                var typeKey=BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(type);
                if(typeKey==null)throw new IllegalArgumentException("Unknown native block entity type in source packet");
                // The native wire type and position are authoritative, never a contradictory NBT field.
                copy.putString("id",typeKey.toString());
                copy.putInt("x",pos.getX());copy.putInt("y",pos.getY());copy.putInt("z",pos.getZ());
                BlockEntityDataCompat.normalize(copy);
                blockEntities.add(new BlockEntityData(pos.immutable(), copy));
            }
        });
        var result=new Chunk(sections,List.copyOf(blockEntities)).own(owner,ChunkPos.asLong(chunkX,chunkZ));
        validateColumn(result.column,result);return result;
    }

    /**
     * Publishes a completely prepared chunk. Existing snapshot chunks are never replaced. Call on
     * the client thread.
     */
    public synchronized boolean putNewChunk(int chunkX, int chunkZ, Chunk chunk) {
        long key = ChunkPos.asLong(chunkX, chunkZ);
        validateColumn(key,chunk);validateNewBiomes(chunk);
        if (chunks.putIfAbsent(key, chunk) != null) {
            return false;
        }
        addedChunks++;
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
        if (!ownsSource(level)) {
            return null;
        }
        long key = ChunkPos.asLong(chunkX, chunkZ);
        Chunk existing = chunks.get(key);
        if (existing != null) {
            return existing;
        }
        LevelChunk chunk = level.getChunkSource().getChunk(chunkX, chunkZ, ChunkStatus.FULL, false);
        if (chunk == null || chunk.isEmpty()) {
            return null;
        }
        Chunk copy = copyChunk(chunk, level.registryAccess()).own(owner,key);
        putNewChunk(chunkX,chunkZ,copy);
        return chunks.get(key);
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
        if(positions.size()!=states.size())throw new IllegalArgumentException("Mismatched native state update counts");
        for(int i=0;i<positions.size();i++){Objects.requireNonNull(positions.get(i));Objects.requireNonNull(states.get(i));}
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
        NativeSnapshotSection[] original = chunk.sections;
        Map<Integer,Map<Integer,BlockState>> edits=new HashMap<>();
        Map<Long,BlockEntityData> priorEntities=new HashMap<>();
        for(var saved:chunk.blockEntities)priorEntities.put(saved.pos().asLong(),saved);
        var invalidated=new java.util.HashSet<Long>();
        for(int index:changedIndexes) {
            BlockPos pos=positions.get(index);BlockState state=Objects.requireNonNull(states.get(index));
            int section=(pos.getY()>>4)-minSectionY;
            if(section<0||section>=original.length)continue;
            int cell=((pos.getY()&15)<<8)|((pos.getZ()&15)<<4)|(pos.getX()&15);
            edits.computeIfAbsent(section,ignored->new HashMap<>()).put(cell,state);
            long position=pos.asLong();
            var previous=priorEntities.get(position);
            if(previous!=null && (!state.hasBlockEntity() || !nativeTypeMatches(previous.tag,state)))invalidated.add(position);
        }
        if(edits.isEmpty())return chunk;
        NativeSnapshotSection[] sections=original.clone();
        edits.forEach((section,updates)->{
            updates.entrySet().removeIf(edit->{
                int cell=edit.getKey();
                return original[section].getBlockState(cell&15,(cell>>>8)&15,(cell>>>4)&15)==edit.getValue();
            });
            if(!updates.isEmpty())sections[section]=original[section].changed(updates);
        });
        List<BlockEntityData> blockEntities = chunk.blockEntities();
        if (!blockEntities.isEmpty()) {
            List<BlockEntityData> kept = null;
            for (int i = 0; i < blockEntities.size(); i++) {
                BlockEntityData saved = blockEntities.get(i);
                if(invalidated.contains(saved.pos().asLong())) {
                    if (kept == null) kept = new ArrayList<>(blockEntities.subList(0, i));
                } else if (kept != null) {
                    kept.add(saved);
                }
            }
            if (kept != null) blockEntities = List.copyOf(kept);
        }
        return chunk.changed(sections, blockEntities);
    }

    private static boolean nativeTypeMatches(CompoundTag saved,BlockState state) {
        var id=net.minecraft.resources.Identifier.tryParse(saved.getStringOr("id",""));
        return id!=null && BuiltInRegistries.BLOCK_ENTITY_TYPE.getOptional(id)
                .map(type->type.isValid(state)).orElse(false);
    }

    /** The block at {@code pos} as the client had it, or void air where the client had no chunk. */
    public BlockState getBlockState(BlockPos pos) {
        Chunk chunk = chunk(pos.getX() >> 4, pos.getZ() >> 4);
        if (chunk == null) {
            return Blocks.VOID_AIR.defaultBlockState();
        }
        int section = (pos.getY() >> 4) - minSectionY;
        if (section < 0 || section >= chunk.sectionCount()) {
            return Blocks.VOID_AIR.defaultBlockState();
        }
        return chunk.section(section).getBlockState(pos.getX() & 15, pos.getY() & 15, pos.getZ() & 15);
    }

    /**
     * Re-creates the block entity from its saved data, for a server world.
     *
     * @param state the block the entity belongs to, as it is in the world the entity is placed in
     * @return the entity, or {@code null} if its type or its data is unknown
     */
    public BlockEntity loadBlockEntity(BlockEntityData data, BlockState state, HolderLookup.Provider registries) {
        CompoundTag tag = data.tag();
        BlockEntityDataCompat.normalize(tag, registries);
        return BlockEntity.loadStatic(data.pos(), state, tag, registries);
    }
}
