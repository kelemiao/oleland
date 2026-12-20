package io.github.kelemiao.oleland.export;

import io.github.kelemiao.oleland.sandbox.SandboxServer;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import io.github.kelemiao.oleland.snapshot.WorldSnapshot;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.chunk.LevelChunk;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Writes the blocks of the sandbox to a Litematica schematic file (the {@code .litematic} format).
 *
 * <p>Two kinds of export: only the blocks that differ from the snapshot ("changes"), or the whole
 * area the snapshot covers ("whole"). The work is meant to be called on the sandbox server's thread.
 */
public final class LitematicExport {
    /** How many blocks one export may cover at most: bigger boxes are cut down around the player. */
    private static final long MAX_VOLUME = 32_000_000L;
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    private LitematicExport() {
    }

    /**
     * @param whole {@code true} for the whole snapshot area, {@code false} for only what changed
     * @return the file written, or {@code null} when nothing changed
     */
    public static Path write(SandboxSession session, boolean whole, BlockPos centre) throws IOException {
        SandboxServer server = session.server();
        if (server == null) {
            throw new IOException("The sandbox's server is not running");
        }
        ServerLevel level = server.sandboxLevel();
        WorldSnapshot snapshot = session.snapshot();
        if (snapshot == null) {
            throw new IOException("The snapshot is not there");
        }

        Box box = whole ? wholeBox(level, snapshot) : changedBox(level, snapshot, session.changedChunkKeys());
        if (box == null) {
            return null;
        }
        if (box.volume() > MAX_VOLUME) {
            box = cutDown(box, centre);
        }

        CompoundTag root = build(level, box);

        Path dir = FabricLoader.getInstance().getGameDir().resolve("schematics");
        Files.createDirectories(dir);
        Path file = dir.resolve("oleland-" + (whole ? "whole" : "changes") + "-"
                + STAMP.format(LocalDateTime.now()) + ".litematic");
        // Written beside its name and moved into place whole: whoever finds the file by its name
        // (Litematica, another tool, the self-test) never reads half of it, and a write that fails
        // leaves nothing under that name.
        Path part = file.resolveSibling(file.getFileName() + ".part");
        try {
            NbtIo.writeCompressed(root, part);
            Files.move(part, file, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            try {
                Files.deleteIfExists(part);
            } catch (IOException ignored) {
                // The write's own failure is the one to report.
            }
            throw e;
        }
        return file;
    }

    private record Box(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        int sizeX() {
            return maxX - minX + 1;
        }

        int sizeY() {
            return maxY - minY + 1;
        }

        int sizeZ() {
            return maxZ - minZ + 1;
        }

        long volume() {
            return (long) sizeX() * sizeY() * sizeZ();
        }
    }

    private static Box wholeBox(ServerLevel level, WorldSnapshot snapshot) {
        return new Box(snapshot.minChunkX() << 4, level.getMinY(), snapshot.minChunkZ() << 4,
                (snapshot.maxChunkX() << 4) + 15, level.getMaxY(), (snapshot.maxChunkZ() << 4) + 15);
    }

    private static Box changedBox(ServerLevel level, WorldSnapshot snapshot, long[] chunkKeys) {
        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxY = Integer.MIN_VALUE;
        int maxZ = Integer.MIN_VALUE;
        int lowY = level.getMinY();
        int highY = level.getMaxY();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (long key : chunkKeys) {
            int chunkX = ChunkPos.getX(key);
            int chunkZ = ChunkPos.getZ(key);
            if (snapshot.chunk(chunkX, chunkZ) == null) {
                // The client had no chunk there: the snapshot is void air and so is the sandbox.
                continue;
            }
            LevelChunk chunk = level.getChunk(chunkX, chunkZ);
            int baseX = chunkX << 4;
            int baseZ = chunkZ << 4;
            for (int localX = 0; localX < 16; localX++) {
                for (int localZ = 0; localZ < 16; localZ++) {
                    for (int y = lowY; y <= highY; y++) {
                        pos.set(baseX + localX, y, baseZ + localZ);
                        if (chunk.getBlockState(pos) == snapshot.getBlockState(pos)) {
                            continue;
                        }
                        if (pos.getX() < minX) minX = pos.getX();
                        if (pos.getX() > maxX) maxX = pos.getX();
                        if (pos.getY() < minY) minY = pos.getY();
                        if (pos.getY() > maxY) maxY = pos.getY();
                        if (pos.getZ() < minZ) minZ = pos.getZ();
                        if (pos.getZ() > maxZ) maxZ = pos.getZ();
                    }
                }
            }
        }
        if (minX == Integer.MAX_VALUE) {
            return null;
        }
        return new Box(minX, minY, minZ, maxX, maxY, maxZ);
    }

    /** Cuts the box down around {@code centre} so that no more than {@link #MAX_VOLUME} blocks are in it. */
    private static Box cutDown(Box box, BlockPos centre) {
        int side = (int) Math.sqrt((double) MAX_VOLUME / box.sizeY());
        int half = Math.max(0, side / 2);
        int cx = clamp(centre.getX(), box.minX() + half, box.maxX() - half);
        int cz = clamp(centre.getZ(), box.minZ() + half, box.maxZ() - half);
        return new Box(Math.max(box.minX(), cx - half), box.minY(), Math.max(box.minZ(), cz - half),
                Math.min(box.maxX(), cx + half), box.maxY(), Math.min(box.maxZ(), cz + half));
    }

    private static int clamp(int value, int min, int max) {
        return value < min ? min : Math.min(value, max);
    }

    private static CompoundTag build(ServerLevel level, Box box) {
        int sizeX = box.sizeX();
        int sizeY = box.sizeY();
        int sizeZ = box.sizeZ();
        long volume = box.volume();

        Map<BlockState, Integer> paletteIndex = new HashMap<>();
        List<BlockState> palette = new ArrayList<>();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

        // First pass: the palette of states (and the number of blocks that are not air, for the metadata).
        for (int chunkZ = box.minZ() >> 4; chunkZ <= box.maxZ() >> 4; chunkZ++) {
            for (int chunkX = box.minX() >> 4; chunkX <= box.maxX() >> 4; chunkX++) {
                LevelChunk chunk = level.getChunk(chunkX, chunkZ);
                int x0 = Math.max(box.minX(), chunkX << 4);
                int x1 = Math.min(box.maxX(), (chunkX << 4) + 15);
                int z0 = Math.max(box.minZ(), chunkZ << 4);
                int z1 = Math.min(box.maxZ(), (chunkZ << 4) + 15);
                for (int y = box.minY(); y <= box.maxY(); y++) {
                    for (int z = z0; z <= z1; z++) {
                        for (int x = x0; x <= x1; x++) {
                            BlockState state = chunk.getBlockState(pos.set(x, y, z));
                            if (!paletteIndex.containsKey(state)) {
                                paletteIndex.put(state, palette.size());
                                palette.add(state);
                            }
                        }
                    }
                }
            }
        }

        int bits = Math.max(2, 32 - Integer.numberOfLeadingZeros(palette.size() - 1));
        long[] words = new long[(int) ((volume * bits + 63L) / 64L)];
        ListTag blockEntities = new ListTag();
        int totalBlocks = 0;

        // Second pass: the indices into the palette, packed one after another with no padding between
        // them (the bit array Litematica reads, where a value may run over into the next long).
        for (int chunkZ = box.minZ() >> 4; chunkZ <= box.maxZ() >> 4; chunkZ++) {
            for (int chunkX = box.minX() >> 4; chunkX <= box.maxX() >> 4; chunkX++) {
                LevelChunk chunk = level.getChunk(chunkX, chunkZ);
                int x0 = Math.max(box.minX(), chunkX << 4);
                int x1 = Math.min(box.maxX(), (chunkX << 4) + 15);
                int z0 = Math.max(box.minZ(), chunkZ << 4);
                int z1 = Math.min(box.maxZ(), (chunkZ << 4) + 15);
                for (int y = box.minY(); y <= box.maxY(); y++) {
                    for (int z = z0; z <= z1; z++) {
                        for (int x = x0; x <= x1; x++) {
                            pos.set(x, y, z);
                            BlockState state = chunk.getBlockState(pos);
                            if (!state.isAir()) {
                                totalBlocks++;
                            }
                            long index = ((long) (y - box.minY()) * sizeZ + (z - box.minZ())) * sizeX
                                    + (x - box.minX());
                            long bitStart = index * bits;
                            int word = (int) (bitStart >>> 6);
                            int offset = (int) (bitStart & 63L);
                            long value = paletteIndex.get(state);
                            words[word] |= value << offset;
                            if (offset + bits > 64) {
                                words[word + 1] |= value >>> (64 - offset);
                            }
                            if (state.hasBlockEntity()) {
                                BlockEntity blockEntity = chunk.getBlockEntity(pos);
                                if (blockEntity != null) {
                                    CompoundTag entry = new CompoundTag();
                                    entry.putString("pos", (x - box.minX()) + " " + (y - box.minY()) + " "
                                            + (z - box.minZ()));
                                    entry.put("nbt", blockEntity.saveWithFullMetadata(level.registryAccess()));
                                    blockEntities.add(entry);
                                }
                            }
                        }
                    }
                }
            }
        }

        ListTag paletteTag = new ListTag();
        for (BlockState state : palette) {
            CompoundTag entry = new CompoundTag();
            entry.putString("Name", BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString());
            if (!state.getProperties().isEmpty()) {
                CompoundTag properties = new CompoundTag();
                for (Property<?> property : state.getProperties()) {
                    properties.putString(property.getName(), propertyName(state, property));
                }
                entry.put("Properties", properties);
            }
            paletteTag.add(entry);
        }

        CompoundTag region = new CompoundTag();
        CompoundTag position = new CompoundTag();
        position.putInt("x", 0);
        position.putInt("y", 0);
        position.putInt("z", 0);
        region.put("Position", position);
        region.put("Size", size(sizeX, sizeY, sizeZ));
        region.put("BlockStatePalette", paletteTag);
        region.putLongArray("BlockStates", words);
        region.put("BlockEntities", blockEntities);
        region.put("Entities", new ListTag());

        long now = System.currentTimeMillis();
        CompoundTag metadata = new CompoundTag();
        metadata.putString("Name", "Oleland export");
        metadata.putString("Author", "Oleland");
        metadata.putString("Description", "Exported from the Oleland sandbox");
        metadata.put("EnclosingSize", size(sizeX, sizeY, sizeZ));
        metadata.putInt("RegionCount", 1);
        metadata.putInt("TotalBlocks", totalBlocks);
        metadata.putInt("TotalVolume", (int) volume);
        metadata.putLong("TimeCreated", now);
        metadata.putLong("TimeModified", now);

        CompoundTag regions = new CompoundTag();
        regions.put("Oleland", region);

        CompoundTag root = new CompoundTag();
        root.putInt("MinecraftDataVersion", SharedConstants.getCurrentVersion().dataVersion().version());
        root.putInt("Version", 7);
        root.put("Metadata", metadata);
        root.put("Regions", regions);
        return root;
    }

    private static CompoundTag size(int x, int y, int z) {
        CompoundTag size = new CompoundTag();
        size.putInt("x", x);
        size.putInt("y", y);
        size.putInt("z", z);
        return size;
    }

    private static <T extends Comparable<T>> String propertyName(BlockState state, Property<T> property) {
        return property.getName(state.getValue(property));
    }
}
