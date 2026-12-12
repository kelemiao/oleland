package io.github.kelemiao.oleland.snapshot;

import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import net.minecraft.world.level.levelgen.FlatLevelSource;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.flat.FlatLevelGeneratorSettings;
import io.netty.buffer.Unpooled;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * A flat generator that yields the snapshot's chunks instead of flat layers.
 *
 * <p>Placing the blocks here, while the chunk is still being generated, leaves heightmaps, lighting and
 * the later generation steps to the vanilla pipeline; the flat generator's own surface, carving and
 * decoration steps do nothing. Chunks the snapshot does not have stay what the flat settings describe,
 * which is void.
 *
 * <p>It encodes as the {@link FlatLevelSource} it extends, so the sandbox world needs no registry entry
 * of its own. Decoding gives a plain flat generator; the sandbox world is never loaded a second time.
 *
 * <p>The world is made before the snapshot exists, and no chunk of it is generated until a player is to
 * be placed in it: the snapshot is given to the generator after the world's data is loaded, before the
 * player logs in, see {@link #retarget}.
 */
public final class SnapshotChunkGenerator extends FlatLevelSource {
    private static final int BIOME_CELLS = 4;

    private volatile WorldSnapshot snapshot;
    // All three are set once the world's registries exist and before any chunk is generated.
    private volatile HolderLookup.Provider registries;
    private volatile Registry<Biome> biomes;
    private volatile PalettedContainerFactory containers;

    public SnapshotChunkGenerator(FlatLevelGeneratorSettings settings) {
        super(settings);
    }

    /**
     * Gives the generator the snapshot to place. Must be called before any chunk is generated, which is
     * to say before a player is placed; a generation worker may read it from then on.
     */
    public void retarget(WorldSnapshot snapshot) {
        this.snapshot = snapshot;
    }

    /** Gives the generator the registries the sandbox world was created with. */
    public void bind(RegistryAccess registries) {
        this.registries = registries;
        this.biomes = registries.lookupOrThrow(Registries.BIOME);
        this.containers = PalettedContainerFactory.create(registries);
    }

    @Override
    public CompletableFuture<ChunkAccess> fillFromNoise(Blender blender, RandomState randomState,
                                                        StructureManager structureManager, ChunkAccess chunk) {
        ChunkPos pos = chunk.getPos();
        WorldSnapshot taken = snapshot;
        WorldSnapshot.Chunk data = taken == null ? null : taken.chunk(pos.x, pos.z);
        if (data == null) {
            return super.fillFromNoise(blender, randomState, structureManager, chunk);
        }

        // Called on a generation worker: the snapshot is immutable, and the chunk is not shared yet.
        LevelChunkSection[] target = chunk.getSections();
        LevelChunkSection[] source = data.sections();
        if (target.length != source.length) {
            throw new IllegalStateException("The sandbox has " + target.length + " sections per column, the snapshot "
                    + source.length);
        }
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            for (int i = 0; i < target.length; i++) {
                buffer.clear();
                source[i].write(buffer);
                target[i].read(buffer);
                // The block states are shared registries and can be taken over as they are. The biomes
                // below are replaced, because the snapshot's belong to the world it was taken in.
                target[i] = new LevelChunkSection(target[i].getStates(), withLocalBiomes(source[i]));
            }
        } finally {
            buffer.release();
        }

        for (WorldSnapshot.BlockEntityData saved : data.blockEntities()) {
            BlockState state = chunk.getBlockState(saved.pos());
            if (!state.hasBlockEntity()) {
                continue;
            }
            BlockEntity blockEntity = taken.loadBlockEntity(saved, state, registries);
            if (blockEntity != null) {
                chunk.setBlockEntity(blockEntity);
            }
        }
        return CompletableFuture.completedFuture(chunk);
    }

    /**
     * The section's biomes, each swapped for the biome of the same id in the sandbox world. The numbers
     * a biome is sent by are only meaningful within one registry, so they cannot be copied by value.
     */
    private PalettedContainer<Holder<Biome>> withLocalBiomes(LevelChunkSection section) {
        PalettedContainer<Holder<Biome>> local = containers.createForBiomes();
        Map<Holder<Biome>, Holder<Biome>> swapped = new HashMap<>();
        for (int x = 0; x < BIOME_CELLS; x++) {
            for (int y = 0; y < BIOME_CELLS; y++) {
                for (int z = 0; z < BIOME_CELLS; z++) {
                    Holder<Biome> biome = section.getNoiseBiome(x, y, z);
                    Holder<Biome> replacement = swapped.computeIfAbsent(biome, this::localBiome);
                    local.set(x, y, z, replacement);
                }
            }
        }
        return local;
    }

    /** The biome as the sandbox world knows it; the original when the sandbox does not have it. */
    private Holder<Biome> localBiome(Holder<Biome> biome) {
        return biome.unwrapKey().flatMap(biomes::get).<Holder<Biome>>map(local -> local).orElse(biome);
    }

    /** The snapshot did not include any mobs, so nothing is placed when a chunk is generated. */
    @Override
    public void spawnOriginalMobs(WorldGenRegion region) {
    }
}
