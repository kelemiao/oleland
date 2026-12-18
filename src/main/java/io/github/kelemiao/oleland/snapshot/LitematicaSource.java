package io.github.kelemiao.oleland.snapshot;

import com.mojang.brigadier.exceptions.CommandSyntaxException;

import io.github.kelemiao.oleland.OlelandClient;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainerFactory;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The schematic placement Litematica is showing, turned into the world a sandbox starts from.
 *
 * <p>Litematica is asked through reflection by its own class and method names, so the mod is only
 * needed when a sandbox is opened with Litematica as its content. The schematic file itself is read
 * here, without Litematica's classes, so the coordinates and the block states are the ones
 * Litematica would place in the world: the region of every enabled sub-region, moved by the
 * placement's origin, turned by the placement's rotation and mirror and then by the sub-region's.
 */
public final class LitematicaSource {
    private LitematicaSource() {
    }

    /**
     * Copies the enabled schematic placement of Litematica into a snapshot, in the world coordinates
     * it is shown at: its origin is where the placement is, its rotation and mirror are the
     * placement's.
     *
     * @param level the client world that the block states are read with
     * @return the snapshot of the projection
     * @throws IllegalStateException if Litematica is not installed, has no enabled placement, or its
     *                               schematic cannot be read
     */
    public static WorldSnapshot capture(ClientLevel level) {
        if (!FabricLoader.getInstance().isModLoaded("litematica")) {
            throw new IllegalStateException(
                    "Litematica is not installed, so there is no schematic projection to take the sandbox from");
        }
        Object placement = thePlacement();
        try {
            return capture(level, placement);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Litematica's schematic placement could not be read", failure);
        }
    }

    private static Object thePlacement() {
        try {
            Class<?> dataManager = Class.forName("fi.dy.masa.litematica.data.DataManager");
            Object manager = dataManager.getMethod("getSchematicPlacementManager").invoke(null);
            Object selected = call(manager, "getSelectedSchematicPlacement");
            if (selected != null && Boolean.TRUE.equals(call(selected, "isEnabled"))) {
                return selected;
            }
            Object all = call(manager, "getAllSchematicsPlacements");
            if (all instanceof List<?> placements) {
                for (Object placement : placements) {
                    if (placement != null && Boolean.TRUE.equals(call(placement, "isEnabled"))) {
                        return placement;
                    }
                }
            }
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Litematica's schematic placements could not be read", failure);
        }
        throw new IllegalStateException(
                "Litematica has no enabled schematic placement, so there is no projection to take the sandbox from");
    }

    private static Object call(Object target, String method) throws ReflectiveOperationException {
        Method found = target.getClass().getMethod(method);
        return found.invoke(target);
    }

    private static WorldSnapshot capture(ClientLevel level, Object placement) throws ReflectiveOperationException {
        Path file = (Path) call(placement, "getSchematicFile");
        BlockPos origin = (BlockPos) call(placement, "getOrigin");
        Rotation rotation = (Rotation) call(placement, "getRotation");
        Mirror mirror = (Mirror) call(placement, "getMirror");
        Map<?, ?> subRegions = (Map<?, ?>) call(placement, "getEnabledRelativeSubRegionPlacements");
        if (file == null || origin == null || rotation == null || mirror == null || subRegions == null) {
            throw new IllegalStateException("Litematica's schematic placement is not complete");
        }

        CompoundTag root;
        try {
            root = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
        } catch (IOException failure) {
            throw new IllegalStateException("Litematica's schematic file " + file + " could not be read", failure);
        }
        CompoundTag regions = root.getCompound("Regions").orElse(null);
        if (regions == null) {
            throw new IllegalStateException("Litematica's schematic file " + file + " has no regions");
        }

        RegistryAccess registries = level.registryAccess();
        HolderLookup<Block> blocks = registries.lookupOrThrow(Registries.BLOCK);
        PalettedContainerFactory containers = PalettedContainerFactory.create(registries);
        int minSectionY = level.getMinSectionY();
        int sectionsPerColumn = level.getSectionsCount();

        Map<Long, LevelChunkSection[]> sectionsByChunk = new HashMap<>();
        Map<Long, List<WorldSnapshot.BlockEntityData>> blockEntitiesByChunk = new HashMap<>();

        for (String regionName : regions.keySet()) {
            Object sub = subRegions.get(regionName);
            if (sub == null) {
                // This sub-region is disabled in the placement, so Litematica does not show it.
                continue;
            }
            CompoundTag region = regions.getCompound(regionName).orElse(null);
            if (region == null) {
                continue;
            }
            BlockPos subPos = (BlockPos) call(sub, "getPos");
            Rotation subRotation = (Rotation) call(sub, "getRotation");
            Mirror subMirror = (Mirror) call(sub, "getMirror");
            if (subPos == null || subRotation == null || subMirror == null) {
                continue;
            }

            ListTag paletteTag = region.getList("BlockStatePalette").orElse(null);
            long[] packed = region.getLongArray("BlockStates").orElse(null);
            if (paletteTag == null || paletteTag.size() == 0 || packed == null) {
                continue;
            }

            BlockPos regionSize = readPos(region.getCompoundOrEmpty("Size"));
            int sizeX = Math.abs(regionSize.getX());
            int sizeY = Math.abs(regionSize.getY());
            int sizeZ = Math.abs(regionSize.getZ());
            if (sizeX == 0 || sizeY == 0 || sizeZ == 0) {
                continue;
            }

            BlockPos posEndRel = relativeEnd(regionSize).offset(subPos);
            BlockPos posMinRel = minCorner(subPos, posEndRel);
            BlockPos regionPosTransformed = transform(subPos, mirror, rotation);
            BlockPos regionPosAbs = regionPosTransformed.offset(origin);
            Rotation rotationCombined = rotation.getRotated(subRotation);
            Mirror stateMirror = subMirror;
            if (stateMirror != Mirror.NONE
                    && (rotation == Rotation.CLOCKWISE_90 || rotation == Rotation.COUNTERCLOCKWISE_90)) {
                stateMirror = stateMirror == Mirror.FRONT_BACK ? Mirror.LEFT_RIGHT : Mirror.FRONT_BACK;
            }
            RegionPose pose = new RegionPose(subPos, posMinRel, regionPosAbs, mirror, rotation, subMirror,
                    subRotation, stateMirror, rotationCombined);

            int bits = Math.max(2, 32 - Integer.numberOfLeadingZeros(paletteTag.size() - 1));
            BlockState[] palette = new BlockState[paletteTag.size()];
            for (int i = 0; i < palette.length; i++) {
                palette[i] = parseState(blocks, paletteTag.getCompoundOrEmpty(i));
            }

            long layer = (long) sizeX * sizeZ;
            for (int y = 0; y < sizeY; y++) {
                for (int z = 0; z < sizeZ; z++) {
                    for (int x = 0; x < sizeX; x++) {
                        int value = getAt(packed, y * layer + (long) z * sizeX + x, bits);
                        if (value < 0 || value >= palette.length) {
                            continue;
                        }
                        BlockState state = palette[value];
                        if (state == null || state.is(Blocks.AIR)) {
                            continue;
                        }
                        BlockPos world = pose.world(x, y, z);
                        int sectionIndex = (world.getY() >> 4) - minSectionY;
                        if (sectionIndex < 0 || sectionIndex >= sectionsPerColumn) {
                            continue;
                        }
                        long key = ChunkPos.asLong(world.getX() >> 4, world.getZ() >> 4);
                        LevelChunkSection[] sections = sectionsByChunk.get(key);
                        if (sections == null) {
                            sections = new LevelChunkSection[sectionsPerColumn];
                            for (int i = 0; i < sectionsPerColumn; i++) {
                                sections[i] = new LevelChunkSection(containers);
                            }
                            sectionsByChunk.put(key, sections);
                        }
                        sections[sectionIndex].setBlockState(world.getX() & 15, world.getY() & 15,
                                world.getZ() & 15, pose.turn(state));
                    }
                }
            }

            // Litematica's own list: every tag is a block entity's data, x/y/z where it sits in the region.
            ListTag tiles = region.getList("TileEntities").orElse(null);
            if (tiles != null) {
                for (int i = 0; i < tiles.size(); i++) {
                    CompoundTag tile = tiles.getCompoundOrEmpty(i);
                    if (tile.isEmpty()) {
                        continue;
                    }
                    putBlockEntity(tile, tile.getIntOr("x", 0), tile.getIntOr("y", 0), tile.getIntOr("z", 0),
                            pose, sizeX, sizeY, sizeZ, blockEntitiesByChunk);
                }
            }
            // Our own export keeps the position apart from the data: {pos: "x y z", nbt: {...}}.
            ListTag exported = region.getList("BlockEntities").orElse(null);
            if (exported != null) {
                for (int i = 0; i < exported.size(); i++) {
                    CompoundTag wrapper = exported.getCompoundOrEmpty(i);
                    CompoundTag data = wrapper.getCompound("nbt").orElse(null);
                    if (data == null) {
                        continue;
                    }
                    String[] parts = wrapper.getStringOr("pos", "").trim().split("\\s+");
                    if (parts.length != 3) {
                        continue;
                    }
                    try {
                        putBlockEntity(data, Integer.parseInt(parts[0]), Integer.parseInt(parts[1]),
                                Integer.parseInt(parts[2]), pose, sizeX, sizeY, sizeZ, blockEntitiesByChunk);
                    } catch (NumberFormatException ignored) {
                        // Not a position this reader knows how to place.
                    }
                }
            }
        }

        Map<Long, WorldSnapshot.Chunk> chunks = new HashMap<>();
        for (Map.Entry<Long, LevelChunkSection[]> entry : sectionsByChunk.entrySet()) {
            List<WorldSnapshot.BlockEntityData> blockEntities = blockEntitiesByChunk.get(entry.getKey());
            chunks.put(entry.getKey(), new WorldSnapshot.Chunk(entry.getValue(),
                    blockEntities == null ? List.of() : List.copyOf(blockEntities)));
        }
        OlelandClient.LOGGER.info("Litematica projection: {} chunks of the placement at {} are the snapshot of the sandbox",
                chunks.size(), origin);
        return WorldSnapshot.of(level.dimension(), minSectionY, chunks);
    }

    private static void putBlockEntity(CompoundTag data, int localX, int localY, int localZ, RegionPose pose,
                                       int sizeX, int sizeY, int sizeZ,
                                       Map<Long, List<WorldSnapshot.BlockEntityData>> out) {
        if (localX < 0 || localX >= sizeX || localY < 0 || localY >= sizeY || localZ < 0 || localZ >= sizeZ) {
            return;
        }
        BlockPos world = pose.world(localX, localY, localZ);
        CompoundTag tag = data.copy();
        tag.putInt("x", world.getX());
        tag.putInt("y", world.getY());
        tag.putInt("z", world.getZ());
        long key = ChunkPos.asLong(world.getX() >> 4, world.getZ() >> 4);
        out.computeIfAbsent(key, ignored -> new ArrayList<>())
                .add(new WorldSnapshot.BlockEntityData(world.immutable(), tag));
    }

    private static int getAt(long[] packed, long index, int bits) {
        long start = index * bits;
        int word = (int) (start >>> 6);
        int offset = (int) (start & 63L);
        if (word < 0 || word >= packed.length) {
            return 0;
        }
        long value = packed[word] >>> offset;
        if (offset + bits > 64 && word + 1 < packed.length) {
            value |= packed[word + 1] << (64 - offset);
        }
        return (int) (value & ((1L << bits) - 1L));
    }

    private static BlockState parseState(HolderLookup<Block> blocks, CompoundTag entry) {
        String name = entry.getStringOr("Name", "");
        if (name.isEmpty()) {
            return null;
        }
        CompoundTag properties = entry.getCompoundOrEmpty("Properties");
        StringBuilder text = new StringBuilder(name);
        if (!properties.keySet().isEmpty()) {
            text.append('[');
            boolean first = true;
            for (String key : properties.keySet()) {
                if (!first) {
                    text.append(',');
                }
                first = false;
                text.append(key).append('=').append(properties.getStringOr(key, ""));
            }
            text.append(']');
        }
        try {
            return BlockStateParser.parseForBlock(blocks, text.toString(), false).blockState();
        } catch (CommandSyntaxException | RuntimeException failure) {
            OlelandClient.LOGGER.warn("Litematica projection: the block {} of the schematic is unknown and is left out",
                    text);
            return null;
        }
    }

    private static BlockPos readPos(CompoundTag tag) {
        return new BlockPos(tag.getIntOr("x", 0), tag.getIntOr("y", 0), tag.getIntOr("z", 0));
    }

    /** The last block of a region of the given size, relative to its start: a negative size runs the other way. */
    private static BlockPos relativeEnd(BlockPos size) {
        return new BlockPos(size.getX() >= 0 ? size.getX() - 1 : size.getX() + 1,
                size.getY() >= 0 ? size.getY() - 1 : size.getY() + 1,
                size.getZ() >= 0 ? size.getZ() - 1 : size.getZ() + 1);
    }

    private static BlockPos minCorner(BlockPos a, BlockPos b) {
        return new BlockPos(Math.min(a.getX(), b.getX()), Math.min(a.getY(), b.getY()),
                Math.min(a.getZ(), b.getZ()));
    }

    /**
     * Litematica's {@code PositionUtils.getTransformedBlockPos}: the mirror first, then the rotation.
     */
    private static BlockPos transform(BlockPos pos, Mirror mirror, Rotation rotation) {
        int x = pos.getX();
        int y = pos.getY();
        int z = pos.getZ();
        boolean mirrored = mirror != Mirror.NONE;
        if (mirror == Mirror.LEFT_RIGHT) {
            z = -z;
        } else if (mirror == Mirror.FRONT_BACK) {
            x = -x;
        }
        switch (rotation) {
            case CLOCKWISE_90:
                return new BlockPos(-z, y, x);
            case COUNTERCLOCKWISE_90:
                return new BlockPos(z, y, -x);
            case CLOCKWISE_180:
                return new BlockPos(-x, y, -z);
            default:
                return mirrored ? new BlockPos(x, y, z) : pos;
        }
    }

    /**
     * Where one region of the placement sits in the world and how its blocks turn, as Litematica's
     * {@code placeBlocksToWorld} works them out.
     */
    private record RegionPose(BlockPos regionPos, BlockPos posMinRel, BlockPos regionPosAbs, Mirror mirror,
                              Rotation rotation, Mirror subMirror, Rotation subRotation, Mirror stateMirror,
                              Rotation rotationCombined) {

        BlockPos world(int x, int y, int z) {
            BlockPos within = new BlockPos(posMinRel.getX() + x - regionPos.getX(),
                    posMinRel.getY() + y - regionPos.getY(),
                    posMinRel.getZ() + z - regionPos.getZ());
            BlockPos pos = transform(within, mirror, rotation);
            pos = transform(pos, subMirror, subRotation);
            return pos.offset(regionPosAbs.getX(), regionPosAbs.getY(), regionPosAbs.getZ());
        }

        BlockState turn(BlockState state) {
            BlockState turned = state;
            if (mirror != Mirror.NONE) {
                turned = turned.mirror(mirror);
            }
            if (stateMirror != Mirror.NONE) {
                turned = turned.mirror(stateMirror);
            }
            if (rotationCombined != Rotation.NONE) {
                turned = turned.rotate(rotationCombined);
            }
            return turned;
        }
    }
}
