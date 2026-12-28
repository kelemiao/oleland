package io.github.kelemiao.oleland.bridge;

import io.github.kelemiao.oleland.bridge.mixin.EntityIdAccessor;
import io.github.kelemiao.oleland.bridge.mixin.EntityTickListAccessor;
import java.io.IOException;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

/** Limited to independent item and TNT entities from a frozen dedicated test world. */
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
        if ((entity.getType() != EntityType.ITEM && entity.getType() != EntityType.TNT)
                || entity.isRemoved() || entity.isVehicle() || entity.isPassenger())
            throw new IOException("Unsupported entity or passenger relationship");
        var errors = new ProblemReporter.Collector();
        var output = TagValueOutput.createWithContext(errors, entity.registryAccess());
        if (!entity.save(output) || !errors.isEmpty()) throw new IOException("Entity serialization failed");
        var data = output.buildResult();
        validate(data, entity.chunkPosition(), entity.level());
        if (entity instanceof PrimedTnt tnt && tnt.getFuse() != data.getShort("fuse").orElseThrow()
                || entity instanceof ItemEntity item && item.getAge() != data.getShort("Age").orElseThrow())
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
        if (!level.areEntitiesActuallyLoadedAndTicking(owner))
            throw new IOException("Entity storage not ready");
        var active = ticking(level);
        var order = active.stream().map(e -> new Track(e.getUUID(), e.chunkPosition())).toList();
        if (!order.equals(previous)) {
            previous = order;
            epoch = UUID.randomUUID();
        }
        var entries = new ListTag();
        var ids = new HashSet<UUID>();
        for (int i = 0; i < active.size(); i++) {
            var entity = active.get(i);
            if (!owner.equals(entity.chunkPosition())) continue;
            if (entries.size() >= MAX_ENTITIES || !ids.add(entity.getUUID()) || entity.tickCount < 0)
                throw new IOException("Invalid ticking entity set");
            var entry = new CompoundTag();
            entry.putInt("order", i);
            entry.putInt("ticks", entity.tickCount);
            if (entity instanceof ItemEntity) entry.putInt("itemPhase", entity.getId() & 3);
            entry.put("data", save(entity));
            entries.add(entry);
        }
        // An accessible but inactive entity must never turn into an empty imported chunk.
        for (var visible : level.getAllEntities()) {
            if (owner.equals(visible.chunkPosition()) && !ids.remove(visible.getUUID()))
                throw new IOException("Visible entity is not ticking");
        }
        if (!ids.isEmpty()) throw new IOException("Inconsistent ticking entity index");
        var metadata = new CompoundTag();
        metadata.putString("epoch", epoch.toString());
        metadata.putInt("count", entries.size());
        metadata.put("entries", entries);
        frame.put(KEY, metadata);
    }

    record Saved(UUID id, int ticks, int itemPhase, CompoundTag data) {}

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
                if (index <= last || index >= MAX_TICKING_ENTITIES || !ids.add(id)
                        || ordered.putIfAbsent(index, new Saved(id, ticks.intValue(), phase, entity)) != null)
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
                    || !save(entity).equals(saved.data())) throw new IOException("Entity changed on activation");
        }
        System.out.println("VERIFIED active entities=" + actual.size());
    }
}
