package io.github.kelemiao.oleland.bridge;

import io.github.kelemiao.oleland.bridge.mixin.EntityIdAccessor;
import io.github.kelemiao.oleland.bridge.mixin.EntityTickListAccessor;
import io.github.kelemiao.oleland.kernel.nativeplay.NativeRailPhase;
import java.io.IOException;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

/** Limited to independent item, TNT, plain falling material and restricted vanilla minecarts in a frozen dedicated world. */
final class FabricActiveEntities {
    static final String KEY = "oleland:active_entities";
    private static final int MAX_TICKING_ENTITIES = 16384;
    private static final int MAX_ENTITIES = 1024;
    private record Track(UUID id, ChunkPos owner) {}
    private List<Track> previous;
    private UUID epoch;

    private static List<Entity> ticking(ServerLevel level) throws IOException {
        var list = new ArrayList<Entity>();
        ((EntityTickListAccessor) level).olelandBridge$entityTicks().forEach(entity -> {
            if (list.size() <= MAX_TICKING_ENTITIES) list.add(entity);
        });
        if (list.size() > MAX_TICKING_ENTITIES) throw new IOException("Too many ticking entities");
        return list;
    }

    private static CompoundTag save(Entity entity) throws IOException {
        if ((entity.getType() != EntityType.ITEM && entity.getType() != EntityType.TNT
                && entity.getType() != EntityType.FALLING_BLOCK && !NativeRailPhase.supported(entity))
                || entity.isRemoved() || entity.isVehicle() || entity.isPassenger())
            throw new IOException("Unsupported entity or passenger relationship");
        if (entity instanceof FallingBlockEntity falling && (falling.forceTickAfterTeleportToDuplicate || falling.blockData != null))
            throw new IOException("Unsupported falling block teleport or block-entity data");
        var errors = new ProblemReporter.Collector();
        var output = TagValueOutput.createWithContext(errors, entity.registryAccess());
        if (!entity.save(output) || !errors.isEmpty()) throw new IOException("Entity serialization failed");
        var data = output.buildResult();
        validate(data, entity.chunkPosition(), entity.level());
        if (entity instanceof PrimedTnt tnt && tnt.getFuse() != data.getShort("fuse").orElseThrow()
                || entity instanceof ItemEntity item && item.getAge() != data.getShort("Age").orElseThrow()
                || entity instanceof FallingBlockEntity falling && falling.time != data.getInt("Time").orElseThrow())
            throw new IOException("Entity timer would truncate");
        return data;
    }

    private static UUID validate(CompoundTag data, ChunkPos owner, LevelHeightAccessor height) throws IOException {
        if (data.contains("Passengers") || data.contains("Owner") || data.contains("Thrower")
                || data.contains("owner") || data.contains("Leash") || data.contains("leash"))
            throw new IOException("Linked entity requires its origin");
        switch (data.getStringOr("id", "")) {
            case "minecraft:item" -> {
                if (!(data.get("Age") instanceof ShortTag) || !(data.get("PickupDelay") instanceof ShortTag)
                        || !(data.get("Item") instanceof CompoundTag)) throw new IOException("Invalid item data");
            }
            case "minecraft:tnt" -> {
                if (!(data.get("fuse") instanceof ShortTag fuse) || fuse.shortValue() <= 0)
                    throw new IOException("Invalid TNT fuse");
            }
            case "minecraft:falling_block" -> {
                // Only plain vanilla materials; no tile payload, anvil damage, or teleport duplication state.
                var state = data.getCompound("BlockState").orElseThrow(() -> new IOException("Missing falling state"));
                if (!Set.of("minecraft:sand", "minecraft:red_sand", "minecraft:gravel").contains(state.getStringOr("Name",""))
                        || state.contains("Properties") || !(data.get("Time") instanceof IntTag time)
                        || time.intValue() < 0 || time.intValue() > 600 || data.getBooleanOr("HurtEntities",true)
                        || data.contains("TileEntityData")) throw new IOException("Unsupported falling material or state");
            }
            case "minecraft:minecart","minecraft:chest_minecart","minecraft:hopper_minecart" -> {}
            default -> throw new IOException("Unsupported active entity type");
        }
        var pos = data.read("Pos", Vec3.CODEC).orElseThrow(() -> new IOException("Missing position"));
        var speed = data.read("Motion", Vec3.CODEC).orElseThrow(() -> new IOException("Missing velocity"));
        var angle = data.read("Rotation", Vec2.CODEC).orElseThrow(() -> new IOException("Missing rotation"));
        if (!Double.isFinite(pos.lengthSqr()) || !Double.isFinite(speed.lengthSqr())
                || !Float.isFinite(angle.x) || !Float.isFinite(angle.y)
                || Math.abs(pos.x) >= 30000000 || Math.abs(pos.z) >= 30000000
                || !owner.equals(new ChunkPos(BlockPos.containing(pos)))
                || height.isOutsideBuildHeight(BlockPos.containing(pos).getY()))
            throw new IOException("Invalid active entity position or motion");
        return data.read("UUID", UUIDUtil.CODEC).orElseThrow(() -> new IOException("Missing entity UUID"));
    }

    void attach(ServerLevel level, ChunkPos owner, CompoundTag frame) throws IOException {
        attach(level, owner, frame, null);
    }

    void attach(ServerLevel level, ChunkPos owner, CompoundTag frame, ServerPlayer player) throws IOException {
        index(level, Set.of(owner), player).attach(owner, frame);
    }

    private record Ordered(int order, Entity entity) {}

    /** Task-local only. Do not keep live references past this frozen server operation. */
    record Index(UUID epoch, Map<ChunkPos, List<Ordered>> groups) {
        void attach(ChunkPos owner, CompoundTag frame) throws IOException {
            var entries = new ListTag();
            for (var row : groups.get(owner)) {
                var entity = row.entity();
                if (!owner.equals(entity.chunkPosition())) throw new IOException("Entity changed chunk during capture");
                var entry = new CompoundTag();
                entry.putInt("order", row.order());
                entry.putInt("ticks", entity.tickCount);
                if (entity instanceof ItemEntity) entry.putInt("itemPhase", entity.getId() & 3);
                if (entity instanceof FallingBlockEntity falling) {
                    var start = falling.getStartPos();
                    if (!validStart(start, entity.level())) throw new IOException("Invalid falling start");
                    entry.putLong("fallingStart", start.asLong());
                }
                var data=save(entity);
                if(NativeRailPhase.supported(entity)){
                    var phase=NativeRailPhase.capture(entity);NativeRailPhase.validateArchive(data,phase);entry.put(NativeRailPhase.KEY,phase);
                }
                entry.put("data", data);
                entries.add(entry);
            }
            var metadata = new CompoundTag();
            metadata.putString("epoch", epoch.toString());
            metadata.putInt("count", entries.size());
            metadata.put("entries", entries);
            frame.put(KEY, metadata);
        }
    }

    Index index(ServerLevel level, Set<ChunkPos> owners, ServerPlayer player) throws IOException {
        var groups = new HashMap<ChunkPos, List<Ordered>>();
        for (var owner : owners) {
            if (!level.areEntitiesActuallyLoadedAndTicking(owner)) throw new IOException("Entity storage not ready");
            groups.put(owner, new ArrayList<>());
        }
        var active = ticking(level);
        var order = active.stream().map(e -> new Track(e.getUUID(), e.chunkPosition())).toList();
        if (!order.equals(previous)) {
            previous = order;
            epoch = UUID.randomUUID();
        }
        var ids = new HashMap<UUID, Entity>();
        for (int i = 0; i < active.size(); i++) {
            var entity = active.get(i);
            // The exact login is serialized by the player codec, never as a second active entity.
            var group = groups.get(entity.chunkPosition());
            if (entity == player || group == null) continue;
            if (ids.size() >= MAX_ENTITIES || ids.put(entity.getUUID(), entity) != null || entity.tickCount < 0)
                throw new IOException("Invalid ticking entity set");
            group.add(new Ordered(i, entity));
        }
        // An accessible but inactive entity must never turn into an empty imported chunk.
        for (var visible : level.getAllEntities()) {
            if (visible != player && owners.contains(visible.chunkPosition()) && ids.remove(visible.getUUID()) != visible)
                throw new IOException("Visible entity is not ticking");
        }
        if (!ids.isEmpty()) throw new IOException("Inconsistent ticking entity index");
        return new Index(epoch, groups);
    }

    private static boolean validStart(BlockPos pos, LevelHeightAccessor height) {
        return !height.isOutsideBuildHeight(pos.getY()) && Math.abs((long)pos.getX()) < 30000000L
                && Math.abs((long)pos.getZ()) < 30000000L;
    }

    record Saved(UUID id, int ticks, int itemPhase, BlockPos fallingStart, CompoundTag railPhase, CompoundTag data) {}

    static final class Import {
        private UUID epoch;
        private final TreeMap<Integer, Saved> ordered = new TreeMap<>();
        private final HashSet<UUID> ids = new HashSet<>();

        void read(CompoundTag frame, ChunkPos owner, LevelHeightAccessor height) throws IOException {
            var data = frame.getCompound(KEY).orElseThrow(() -> new IOException("Missing active entity metadata"));
            var stamp = data.getStringOr("epoch", "");
            try {
                var parsed = UUID.fromString(stamp);
                if (!parsed.toString().equals(stamp) || epoch != null && !epoch.equals(parsed))
                    throw new IOException("Mixed active entity snapshots");
                epoch = parsed;
            } catch (IllegalArgumentException invalid) {
                throw new IOException("Malformed entity epoch", invalid);
            }
            var entries = data.getList("entries").orElseThrow(() -> new IOException("Missing active entity list"));
            if (!(data.get("count") instanceof IntTag count) || count.intValue() != entries.size()
                    || entries.size() + ordered.size() > MAX_ENTITIES) throw new IOException("Invalid entity count");
            int last = -1;
            for (var entry : entries) {
                if (!(entry instanceof CompoundTag tag) || !(tag.get("order") instanceof IntTag number)
                        || !(tag.get("ticks") instanceof IntTag ticks) || ticks.intValue() < 0
                        || !(tag.get("data") instanceof CompoundTag entity)) throw new IOException("Invalid entity record");
                int index = number.intValue();
                var id = validate(entity, owner, height);
                int phase = -1;
                if ("minecraft:item".equals(entity.getStringOr("id", ""))) {
                    if (!(tag.get("itemPhase") instanceof IntTag p) || p.intValue() < 0 || p.intValue() > 3)
                        throw new IOException("Missing or invalid item phase");
                    phase = p.intValue();
                } else if (tag.contains("itemPhase")) throw new IOException("Unexpected item phase");
                BlockPos fallingStart = null;
                if ("minecraft:falling_block".equals(entity.getStringOr("id",""))) {
                    if (!(tag.get("fallingStart") instanceof LongTag start)) throw new IOException("Missing falling start");
                    fallingStart = BlockPos.of(start.longValue());
                    if (!validStart(fallingStart, height)) throw new IOException("Invalid falling start");
                } else if (tag.contains("fallingStart")) throw new IOException("Unexpected falling start");
                CompoundTag rail=null;
                if(NativeRailPhase.supported(entity)){
                    rail=tag.getCompound(NativeRailPhase.KEY).orElseThrow(()->new IOException("Missing native rail phase"));
                    NativeRailPhase.validateArchive(entity,rail);
                }else if(tag.contains(NativeRailPhase.KEY))throw new IOException("Unexpected native rail metadata");
                if (index <= last || index >= MAX_TICKING_ENTITIES || !ids.add(id)
                        || ordered.putIfAbsent(index, new Saved(id, ticks.intValue(), phase, fallingStart, rail, entity)) != null)
                    throw new IOException("Duplicate entity or invalid order");
                last = index;
            }
        }

        List<Saved> entities() { return List.copyOf(ordered.values()); }
    }

    // In 1.21.11 ItemEntity.tick staggers grounded motion by (tickCount + id) % 4.
    // Keep both tickCount and the phase. Never import a foreign runtime id or rewind the allocator.
    private static void alignItemPhase(Entity entity, int phase) throws IOException {
        if (!(entity instanceof ItemEntity) || (entity.getId() & 3) == phase) return;
        var ids = EntityIdAccessor.olelandBridge$idCounter();
        while (true) {
            int last = ids.get();
            int delta = 1 + ((phase - last - 1) & 3);
            if (last < 0 || last > Integer.MAX_VALUE - delta) throw new IOException("Entity id space exhausted");
            if (ids.compareAndSet(last, last + delta)) {
                entity.setId(last + delta);
                return;
            }
        }
    }

    static void restore(ServerLevel level, List<ChunkPos> owners, List<Saved> expected) throws IOException {
        var server = level.getServer();
        var clock = server.tickRateManager();
        if (!server.isSameThread() || level.isHandlingTick() || !clock.isFrozen() || clock.isSteppingForward())
            throw new IOException("Unsafe active entity restore point");
        var targets = Set.copyOf(owners);
        for (var pos : targets)
            if (!level.areEntitiesActuallyLoadedAndTicking(pos)) throw new IOException("Chunk entity load incomplete");
        for (var entity : level.getAllEntities())
            if (targets.contains(entity.chunkPosition())) throw new IOException("Entity already present at target");
        var pending = new ArrayList<Entity>();
        for (var saved : expected) {
            if (level.getEntityInAnyDimension(saved.id()) != null) throw new IOException("UUID already in use");
            var errors = new ProblemReporter.Collector();
            var input = TagValueInput.create(errors, level.registryAccess(), saved.data());
            var entity = EntityType.create(input, level, EntitySpawnReason.LOAD)
                    .orElseThrow(() -> new IOException("Entity load failed"));
            entity.tickCount = saved.ticks();
            if (entity instanceof FallingBlockEntity falling) {
                if (saved.fallingStart() == null) throw new IOException("Missing falling start");
                falling.setStartPos(saved.fallingStart());
            }
            if(NativeRailPhase.supported(entity)){
                NativeRailPhase.requireArchiveCoverage(saved.data(),targets);
                NativeRailPhase.restore(entity,saved.railPhase());
            }
            if (!errors.isEmpty() || !saved.id().equals(entity.getUUID()) || !targets.contains(entity.chunkPosition())
                    || !save(entity).equals(saved.data())) throw new IOException("Lossy entity reload");
            alignItemPhase(entity, saved.itemPhase());
            if (level.getEntity(entity.getId()) != null) throw new IOException("Runtime id already in use");
            pending.add(entity);
        }
        for (var entity : pending)
            if (!level.addFreshEntity(entity)) throw new IOException("Entity registration failed");
        var actual = ticking(level).stream().filter(e -> targets.contains(e.chunkPosition())).toList();
        if (!actual.equals(pending)) throw new IOException("Entity tick order changed");
        for (int i = 0; i < actual.size(); i++) {
            var entity = actual.get(i);
            var saved = expected.get(i);
            if (entity.tickCount != saved.ticks() || level.getEntity(saved.id()) != entity
                    || level.getEntity(entity.getId()) != entity
                    || (entity instanceof ItemEntity && (entity.getId() & 3) != saved.itemPhase())
                    || (entity instanceof FallingBlockEntity falling && !falling.getStartPos().equals(saved.fallingStart()))
                    || (NativeRailPhase.supported(entity) && !NativeRailPhase.capture(entity).equals(saved.railPhase()))
                    || !save(entity).equals(saved.data())) throw new IOException("Entity changed on activation");
        }
        System.out.println("VERIFIED active entities=" + actual.size());
    }
}
