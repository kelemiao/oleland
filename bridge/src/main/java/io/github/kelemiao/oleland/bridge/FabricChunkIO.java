package io.github.kelemiao.oleland.bridge;

import io.github.kelemiao.oleland.kernel.execution.ChunkSnapshot;
import io.github.kelemiao.oleland.kernel.execution.ChunkBatch;
import io.github.kelemiao.oleland.kernel.execution.FrozenSession;
import io.github.kelemiao.oleland.kernel.execution.PlayerSnapshot;
import net.minecraft.server.level.ServerPlayer;
import io.github.kelemiao.oleland.kernel.nativeplay.NativeScheduledPhase;
import io.github.kelemiao.oleland.kernel.nativeplay.NativeNamedRandomPhase;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.*;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.piston.PistonMovingBlockEntity;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import net.minecraft.world.level.chunk.storage.*;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.dimension.BuiltinDimensionTypes;
import net.minecraft.world.level.storage.LevelResource;

/** A single full overworld chunk. Only used in the diagnostic server mod. Never replace a live chunk. */
final class FabricChunkIO {
    private static void check(boolean ok, String key) throws IOException {
        if (!ok) throw new IOException("Snapshot mismatch: " + key);
    }

    static final class Capture {
        final FabricBlockEvents events = new FabricBlockEvents();
        final FabricActiveEntities entities = new FabricActiveEntities();
    }

    private static final class Import {
        final NativeScheduledPhase.Plan ticks = new NativeScheduledPhase.Plan();
        final NativeNamedRandomPhase.Plan rng=new NativeNamedRandomPhase.Plan();
        final FabricBlockEvents.Import events = new FabricBlockEvents.Import();
        final FabricActiveEntities.Import entities = new FabricActiveEntities.Import();
    }

    static CompoundTag capture(MinecraftServer server, int x, int z, Capture capture) {
        final CompoundTag tag;
        try { tag=terrain(server,x,z); } catch(IOException missing){return null;}
        var pos = new ChunkPos(x, z);
        if (tag == null || !capture.events.attach(server.overworld(), pos, tag)) return null;
        try {
            NativeNamedRandomPhase.attach(tag,NativeNamedRandomPhase.capture(server.overworld()));
            capture.entities.attach(server.overworld(), pos, tag);
            return tag;
        } catch (IOException unavailable) {
            com.mojang.logging.LogUtils.getLogger().warn("Unavailable authoritative snapshot at {}: {}", pos, unavailable.getMessage());
            return null;
        }
    }

    static FrozenSession captureSession(MinecraftServer server, List<ChunkBatch.Position> positions,
                                        Capture capture, ServerPlayer player, PlayerSnapshot frame,
                                        Imported expected,io.github.kelemiao.oleland.kernel.execution.WorldContext context) throws IOException {
        var level = server.overworld();
        var owners = new HashSet<ChunkPos>();
        for (var pos : positions) {
            var chunk = new ChunkPos(pos.x(), pos.z());
            if (!level.getChunkSource().isPositionTicking(chunk.toLong())) return null;
            owners.add(chunk);
        }
        if (!owners.contains(player.chunkPosition()) || level.getEntity(frame.id()) != player) return null;
        // One pass over each world-wide queue, even for a 64-chunk machine. Encode one chunk at a time.
        var events = capture.events.index(level, owners);
        if (events == null) return null;
        var entities = capture.entities.index(level, owners, player);
        var check = expected == null ? null : new Readback(expected);
        var phase=new NativeScheduledPhase.Plan();
        var rng=NativeNamedRandomPhase.capture(level);
        var result = FrozenSession.capture(frame, context,positions, (x, z) -> {
            var tag = terrain(server, x, z);
            if (tag == null) return null;
            var owner = new ChunkPos(x, z);
            events.attach(owner, tag);
            entities.attach(owner, tag);
            NativeNamedRandomPhase.attach(tag,rng);
            for(var raw:tag.getCompoundOrEmpty(FabricActiveEntities.KEY).getListOrEmpty("entries")){
                var row=(CompoundTag)raw;
                if(row.contains(io.github.kelemiao.oleland.kernel.nativeplay.NativeRailPhase.KEY))
                    io.github.kelemiao.oleland.kernel.nativeplay.NativeRailPhase.requireArchiveCoverage(row.getCompoundOrEmpty("data"),owners);
            }
            phase.add(tag);
            if (check != null) check.checkChunk(server, x, z, tag);
            return encode(x, z, tag);
        });
        if(result!=null)phase.validate();
        if (check != null && result != null) check.finish();
        return result;
    }

    private static CompoundTag terrain(MinecraftServer server, int x, int z) throws IOException {
        if (!server.isSameThread()) throw new IllegalStateException("Snapshot outside server thread");
        var clock = server.tickRateManager();
        if (!clock.isFrozen() || clock.isSteppingForward()) return null;
        var level = server.overworld();
        var chunk = level.getChunkSource().getChunkNow(x, z);
        if (chunk == null) return null;
        // Vanilla serializes pending ticks relative to the level clock, including their priority.
        var tag = SerializableChunkData.copyOf(level, chunk).write();
        NativeScheduledPhase.attach(level,chunk,tag);
        // A normal piston save records progressO (the previous tick). A frozen handoff needs
        // the current endpoint, read on the same simulation thread as the chunk itself.
        for (var value : tag.getListOrEmpty("block_entities")) {
            var saved = (CompoundTag) value;
            if (!"minecraft:piston".equals(saved.getStringOr("id", ""))) continue;
            var pos = position(saved);
            if (!(chunk.getBlockEntities().get(pos) instanceof PistonMovingBlockEntity moving) || moving.isRemoved())
                return null;
            saved.putFloat("progress", moving.getProgress(1.0F));
        }
        return tag;
    }

    static ChunkSnapshot encode(int x, int z, CompoundTag tag) throws IOException {
        if (tag == null) return null;
        var bytes = new ByteArrayOutputStream();
        NbtIo.write(tag, new DataOutputStream(bytes));
        return new ChunkSnapshot(x, z, tag.getLong("LastUpdate").orElseThrow(), bytes.toByteArray());
    }

    private static CompoundTag decode(ChunkSnapshot snapshot) throws IOException {
        var input = new DataInputStream(new ByteArrayInputStream(snapshot.nbt()));
        var tag = NbtIo.read(input, NbtAccounter.create(16L * 1024 * 1024));
        check(input.read() == -1, "trailing bytes");
        check(tag.getIntOr("DataVersion", -1) == SharedConstants.getCurrentVersion().dataVersion().version(), "DataVersion");
        check(tag.getInt("xPos").orElseThrow() == snapshot.x() && tag.getInt("zPos").orElseThrow() == snapshot.z()
                && tag.getLong("LastUpdate").orElseThrow() == snapshot.gameTime(), "envelope");
        return tag;
    }

    private static BlockPos position(CompoundTag tag) {
        return new BlockPos(tag.getInt("x").orElseThrow(), tag.getInt("y").orElseThrow(), tag.getInt("z").orElseThrow());
    }

    private static BlockPos position(CompoundTag tag, ChunkPos owner, LevelHeightAccessor height) throws IOException {
        var pos = position(tag);
        check(new ChunkPos(pos).equals(owner) && !height.isOutsideBuildHeight(pos.getY()), "position outside chunk");
        return pos;
    }

    private static void validate(MinecraftServer server, CompoundTag tag, Import plan) throws IOException {
        var access = server.registryAccess();
        var type = access.lookupOrThrow(Registries.DIMENSION_TYPE).getValueOrThrow(BuiltinDimensionTypes.OVERWORLD);
        var height = LevelHeightAccessor.create(type.minY(), type.height());
        var factory = PalettedContainerFactory.create(access);
        var biomes = access.lookupOrThrow(Registries.BIOME);
        check(tag.getInt("yPos").orElseThrow() == height.getMinSectionY(), "dimension height");
        var sections = new HashSet<Integer>();
        for (Tag value : tag.getList("sections").orElseThrow()) {
            var section = (CompoundTag) value;
            int y = section.getByte("Y").orElseThrow();
            check(sections.add(y) && y >= height.getMinSectionY() - 1 && y <= height.getMaxSectionY() + 1, "section Y");
            if (y < height.getMinSectionY() || y > height.getMaxSectionY()) {
                check(!section.contains("block_states") && !section.contains("biomes"), "data in light-only section");
                continue;
            }
            var states = section.getCompound("block_states").orElseThrow();
            for (Tag entry : states.getList("palette").orElseThrow()) {
                var state = (CompoundTag) entry;
                var id = Identifier.parse(state.getString("Name").orElseThrow());
                check(BuiltInRegistries.BLOCK.containsKey(id), "unknown block " + id);
                var block = BuiltInRegistries.BLOCK.getValue(id);
                var properties = state.getCompoundOrEmpty("Properties");
                check(block.getStateDefinition().getProperties().size() == properties.size(), "block properties " + id);
                for (var property : block.getStateDefinition().getProperties())
                    check(property.getValue(properties.getString(property.getName()).orElseThrow()).isPresent(), "property " + id);
            }
            var palette = section.getCompound("biomes").orElseThrow();
            for (Tag entry : palette.getList("palette").orElseThrow())
                check(biomes.containsKey(Identifier.parse(entry.asString().orElseThrow())), "unknown biome");
            // Vanilla's normal save loader can recover partial palettes. Imports must reject them.
            factory.blockStatesContainerCodec().parse(NbtOps.INSTANCE, states).getOrThrow();
            factory.biomeContainerCodec().parse(NbtOps.INSTANCE, palette).getOrThrow();
        }
        for (int y = height.getMinSectionY(); y <= height.getMaxSectionY(); y++)
            check(sections.contains(y), "missing section " + y);
        var data = SerializableChunkData.parse(height, factory, tag);
        check(data != null && data.chunkStatus() == ChunkStatus.FULL && data.entities().isEmpty(), "expected full terrain only");
        plan.events.read(tag, data.chunkPos(), height);
        plan.entities.read(tag, data.chunkPos(), height);
        var entities = new HashMap<BlockPos, CompoundTag>();
        for (var entity : data.blockEntities()) {
            var pos = position(entity, data.chunkPos(), height);
            check(entities.put(pos, entity) == null, "duplicate block entity");
            check(BuiltInRegistries.BLOCK_ENTITY_TYPE.containsKey(Identifier.parse(entity.getString("id").orElseThrow())),
                    "unknown block entity");
        }
        for (var section : data.sectionData()) {
            var contents = section.chunkSection();
            if (contents == null || contents.hasOnlyAir()) continue;
            for (int i = 0; i < 4096; i++) {
                int x = i & 15, z = (i >> 4) & 15, y = i >> 8;
                var state = contents.getBlockState(x, y, z);
                if (!state.hasBlockEntity()) continue;
                var pos = data.chunkPos().getBlockAt(x, (section.y() << 4) + y, z);
                var saved = entities.remove(pos);
                check(saved != null, "missing block entity at " + pos);
                var entity = BlockEntity.loadStatic(pos, state, saved, access);
                check(entity != null && entity.getType().isValid(state), "invalid block entity at " + pos);
                if (entity instanceof PistonMovingBlockEntity) {
                    float progress = saved.getFloat("progress").orElseThrow();
                    check(progress >= 0 && progress <= 1, "invalid piston progress at " + pos);
                }
                var original = saved.copy();
                original.remove("keepPacked");
                check(original.equals(entity.saveWithFullMetadata(access)), "lossy block entity at " + pos);
            }
        }
        check(entities.isEmpty(), "orphan block entity");
        for (String key : List.of("block_ticks", "fluid_ticks")) {
            var ticks = tag.getList(key).orElseThrow();
            boolean blocks = key.equals("block_ticks");
            int count = blocks ? data.packedTicks().blocks().size() : data.packedTicks().fluids().size();
            check(ticks.size() == count, "unreadable " + key);
            var unique = new HashSet<String>();
            for (Tag item : ticks) {
                var tick = (CompoundTag) item;
                var pos = position(tick, data.chunkPos(), height);
                var id = Identifier.parse(tick.getString("i").orElseThrow());
                check(blocks ? BuiltInRegistries.BLOCK.containsKey(id) : BuiltInRegistries.FLUID.containsKey(id), "unknown tick type");
                int priority = tick.getInt("p").orElseThrow();
                check(priority >= -3 && priority <= 3 && tick.getInt("t").isPresent(), "tick metadata");
                check(unique.add(id + "/" + pos.asLong()), "duplicate scheduled tick");
            }
        }
    }

    static CompoundTag validateInput(MinecraftServer server, ChunkSnapshot initial) throws IOException {
        return validateInput(server, initial, new Import());
    }

    private static CompoundTag validateInput(MinecraftServer server, ChunkSnapshot initial, Import plan)
            throws IOException {
        var tag = decode(initial);
        validate(server, tag, plan);
        plan.ticks.add(tag);
        plan.rng.add(tag);
        tag.remove(NativeNamedRandomPhase.KEY);
        tag.remove(NativeScheduledPhase.KEY);
        tag.remove(FabricActiveEntities.KEY);
        tag.remove(FabricBlockEvents.KEY);
        return tag;
    }

    record Imported(List<CompoundTag> chunks, List<net.minecraft.world.level.BlockEventData> events,
                    List<FabricActiveEntities.Saved> entities, NativeScheduledPhase.Plan ticks, NativeNamedRandomPhase.Plan rng) {}

    /** Called during SERVER_STARTING, with no live world or region storage. */
    static Imported install(MinecraftServer server, ChunkBatch batch, UUID playerId) throws IOException {
        var root = server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
        var region = root.resolve("region");
        // Main has already created the fresh level.dat. Region storage must still be absent.
        check(root.equals(Path.of("world").toAbsolutePath().normalize()) && !Files.isSymbolicLink(root)
                && !Files.exists(region, LinkOption.NOFOLLOW_LINKS), "world already in use");
        var tags = new ArrayList<CompoundTag>(batch.frames().size());
        var plan = new Import();
        for (var frame : batch.frames()) tags.add(validateInput(server, frame, plan));
        plan.rng.verifyTable(server); // reject incompatible native table before staging
        plan.ticks.validate(); // refuse ambiguous/missing tie order before creating any region file
        var scope=new HashSet<ChunkPos>();
        for(var frame:batch.frames())scope.add(new ChunkPos(frame.x(),frame.z()));
        for(var row:plan.entities.entities())if(row.railPhase()!=null)
            io.github.kelemiao.oleland.kernel.nativeplay.NativeRailPhase.requireArchiveCoverage(row.data(),scope);
        if (playerId != null)
            for (var entity : plan.entities.entities())
                check(!entity.id().equals(playerId), "player UUID also present in active entities");
        // A partial write remains in the disposable staging directory and is never opened by Minecraft.
        var staging = Files.createTempDirectory(root, ".oleland-chunks-");
        var info = new RegionStorageInfo("oleland-test", Level.OVERWORLD, "chunk");
        var files = new LinkedHashMap<Path, List<Integer>>();
        for (int i = 0; i < batch.frames().size(); i++) {
            var frame = batch.frames().get(i);
            var pos = new ChunkPos(frame.x(), frame.z());
            var path = staging.resolve("r." + pos.getRegionX() + "." + pos.getRegionZ() + ".mca");
            files.computeIfAbsent(path, ignored -> new ArrayList<>()).add(i);
        }
        for (var group : files.entrySet()) {
            try (var file = new RegionFile(info, group.getKey(), staging, true)) {
                for (int index : group.getValue()) {
                    var frame = batch.frames().get(index);
                    var tag = tags.get(index);
                    var pos = new ChunkPos(frame.x(), frame.z());
                    try (var output = file.getChunkDataOutputStream(pos)) { NbtIo.write(tag, output); }
                    try (var input = file.getChunkDataInputStream(pos)) {
                        check(input != null && tag.equals(NbtIo.read(input)), "region readback");
                    }
                }
            }
        }
        Files.move(staging, region);
        return new Imported(List.copyOf(tags), plan.events.events(), plan.entities.entities(), plan.ticks, plan.rng);
    }

    /** Verify reloaded native data, not only bytes or the successful creation of the file. */
    static void verify(MinecraftServer server, CompoundTag expected) throws IOException {
        int x = expected.getInt("xPos").orElseThrow(), z = expected.getInt("zPos").orElseThrow();
        check(server.overworld().getChunkSource().isPositionTicking(new ChunkPos(x,z).toLong()), "chunk not ticking");
        var actual = terrain(server, x, z);
        verifyContents(expected, actual);
        System.out.println("VERIFIED loaded chunk " + x + "," + z + " sections=" + palettes(actual).size()
                + " block entities=" + actual.getListOrEmpty("block_entities").size()
                + " block ticks=" + actual.getListOrEmpty("block_ticks").size()
                + " fluid ticks=" + actual.getListOrEmpty("fluid_ticks").size());
    }

    private static void verifyContents(CompoundTag expected, CompoundTag actual) throws IOException {
        check(actual != null, "imported chunk was not loaded");
        check(palettes(expected).equals(palettes(actual)), "terrain or biomes changed on load");
        // The native block entity map has no stable iteration order. Keep tick ordering significant.
        check(blockEntities(expected).equals(blockEntities(actual)), "load changed block_entities");
        for (String key : List.of("block_ticks", "fluid_ticks")) {
            var before = expected.getList(key).orElseThrow();
            var after = actual.getList(key).orElseThrow();
            // Native heap iteration is not dispatch order. Membership (including exact delay/priority)
            // must survive loading. The activation plan separately restores and proves tie order.
            check(before.size()==after.size() && new HashSet<Tag>(before).equals(new HashSet<Tag>(after)), "load changed " + key);
        }
    }

    /** A login listener can still change the frozen world between chunk activation and teleport ACK. */
    private static final class Readback {
        private final Imported expected;
        private final Import actual = new Import();
        private int next;

        Readback(Imported expected) { this.expected = expected; }

        void checkChunk(MinecraftServer server, int x, int z, CompoundTag tag) throws IOException {
            var original = expected.chunks().get(next++);
            check(x == original.getInt("xPos").orElseThrow() && z == original.getInt("zPos").orElseThrow(),
                    "landing region changed");
            verifyContents(original, tag);
            var pos = new ChunkPos(x, z);
            actual.ticks.add(tag);
            actual.rng.add(tag);
            actual.events.read(tag, pos, server.overworld());
            actual.entities.read(tag, pos, server.overworld());
        }

        void finish() throws IOException {
            check(next == expected.chunks().size(), "incomplete login readback");
            expected.ticks().equivalent(actual.ticks);
            expected.rng().verifyLogin(actual.rng);
            check(expected.entities().equals(actual.entities.entities()), "entities changed during login");
            check(expected.events().equals(actual.events.events()), "events changed during login");
        }
    }

    private static Map<BlockPos, CompoundTag> blockEntities(CompoundTag nbt) throws IOException {
        var entries = new HashMap<BlockPos, CompoundTag>();
        for (var value : nbt.getList("block_entities").orElseThrow()) {
            var saved = (CompoundTag) value;
            check(entries.put(position(saved), saved) == null, "duplicate block entity on reload");
        }
        return entries;
    }

    private static Map<Byte, List<CompoundTag>> palettes(CompoundTag nbt) {
        var result = new HashMap<Byte, List<CompoundTag>>();
        for (Tag part : nbt.getListOrEmpty("sections")) {
            var section = (CompoundTag) part;
            if (section.contains("block_states")) result.put(section.getByte("Y").orElseThrow(),
                    List.of(section.getCompoundOrEmpty("block_states"), section.getCompoundOrEmpty("biomes")));
        }
        return result;
    }
}
