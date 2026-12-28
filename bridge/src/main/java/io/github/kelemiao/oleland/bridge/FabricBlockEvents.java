package io.github.kelemiao.oleland.bridge;

import io.github.kelemiao.oleland.bridge.mixin.PendingBlockEventsAccessor;
import java.io.IOException;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockEventData;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;

/** Transfer metadata only. Vanilla region files do not contain the world block event queue. */
final class FabricBlockEvents {
    static final String KEY = "oleland:pending_block_events";
    private static final int LIMIT = 4096;
    private List<BlockEventData> previous;
    private UUID epoch;

    private static Collection<BlockEventData> queue(ServerLevel level) {
        // At a tick boundary runBlockEvents has already reinserted postponed events.
        // blockEventsToReschedule is scratch space, not a second pending queue.
        return ((PendingBlockEventsAccessor) level).olelandBridge$pendingEvents();
    }

    /** Run in the same frozen server task as the terrain capture. */
    boolean attach(ServerLevel level, ChunkPos owner, CompoundTag frame) {
        var index = index(level, Set.of(owner));
        if (index == null) return false;
        index.attach(owner, frame);
        return true;
    }

    record Index(UUID epoch, Map<ChunkPos, ListTag> groups) {
        void attach(ChunkPos owner, CompoundTag frame) {
            var entries = groups.get(owner);
            var data = new CompoundTag();
            data.putString("epoch", epoch.toString());
            data.putInt("count", entries.size());
            data.put("entries", entries);
            frame.put(KEY, data);
        }
    }

    Index index(ServerLevel level, Set<ChunkPos> owners) {
        if (level.isHandlingTick()) return null;
        var events = queue(level);
        if (events.size() > LIMIT) return null;
        var current = new ArrayList<BlockEventData>(events.size());
        for (var e : events) {
            var pos = e.pos().immutable();
            current.add(pos == e.pos() ? e : new BlockEventData(pos, e.block(), e.paramA(), e.paramB()));
        }
        // A mod or a console command can still change the queue between two frozen reads.
        if (!current.equals(previous)) {
            previous = current;
            epoch = UUID.randomUUID();
        }
        var groups = new HashMap<ChunkPos, ListTag>();
        for (var owner : owners) groups.put(owner, new ListTag());
        for (int i = 0; i < current.size(); i++) {
            var event = current.get(i);
            var pos = event.pos();
            var entries = groups.get(new ChunkPos(pos));
            if (entries == null) continue;
            var name = BuiltInRegistries.BLOCK.getKey(event.block());
            if (name == null || BuiltInRegistries.BLOCK.getValue(name) != event.block()) return null;
            var tag = new CompoundTag();
            tag.putInt("order", i);
            tag.putInt("x", pos.getX());
            tag.putInt("y", pos.getY());
            tag.putInt("z", pos.getZ());
            tag.putString("block", name.toString());
            tag.putInt("a", event.paramA());
            tag.putInt("b", event.paramB());
            entries.add(tag);
        }
        return new Index(epoch, groups);
    }

    private static int integer(CompoundTag tag, String key) throws IOException {
        if (!(tag.get(key) instanceof IntTag value)) throw new IOException("Missing event integer " + key);
        return value.intValue();
    }

    static final class Import {
        private String epoch;
        private final TreeMap<Integer, BlockEventData> ordered = new TreeMap<>();
        private final Set<BlockEventData> unique = new HashSet<>();

        void read(CompoundTag frame, ChunkPos owner, LevelHeightAccessor height) throws IOException {
            var data = frame.getCompound(KEY).orElseThrow(() -> new IOException("Missing block events"));
            var stamp = data.getStringOr("epoch", "");
            try {
                if (!UUID.fromString(stamp).toString().equals(stamp)) throw new IOException("Invalid event epoch");
            } catch (IllegalArgumentException invalid) {
                throw new IOException("Malformed event epoch", invalid);
            }
            if (epoch != null && !epoch.equals(stamp)) throw new IOException("Mixed event queues");
            epoch = stamp;
            var entries = data.getList("entries").orElseThrow(() -> new IOException("Missing event list"));
            if (entries.size() != integer(data, "count") || entries.size() + ordered.size() > LIMIT)
                throw new IOException("Invalid event count");
            int last = -1;
            for (var entry : entries) {
                if (!(entry instanceof CompoundTag tag)) throw new IOException("Invalid event record");
                int order = integer(tag, "order");
                if (order <= last || order >= LIMIT) throw new IOException("Invalid event order");
                last = order;
                var pos = new BlockPos(integer(tag, "x"), integer(tag, "y"), integer(tag, "z"));
                if (!owner.equals(new ChunkPos(pos)) || height.isOutsideBuildHeight(pos.getY()))
                    throw new IOException("Block event outside chunk");
                var id = Identifier.tryParse(tag.getStringOr("block", ""));
                if (id == null || !BuiltInRegistries.BLOCK.containsKey(id)) throw new IOException("Unknown event block");
                // A stale event is legal. Vanilla decides whether its block still matches on dispatch.
                var event = new BlockEventData(pos, BuiltInRegistries.BLOCK.getValue(id), integer(tag, "a"), integer(tag, "b"));
                if (!unique.add(event) || ordered.putIfAbsent(order, event) != null)
                    throw new IOException("Duplicate block event or order");
            }
        }

        List<BlockEventData> events() { return List.copyOf(ordered.values()); }
    }

    /** Only after all chunks passed native readback and before acknowledging the bridge. */
    static void restore(ServerLevel level, List<ChunkPos> owners, List<BlockEventData> expected) throws IOException {
        var clock = level.getServer().tickRateManager();
        if (!level.getServer().isSameThread() || !clock.isFrozen() || clock.isSteppingForward() || level.isHandlingTick())
            throw new IOException("Unsafe event restore point");
        var targets = Set.copyOf(owners);
        var queue = queue(level);
        if (queue.stream().anyMatch(e -> targets.contains(new ChunkPos(e.pos()))))
            throw new IOException("Unexpected block events generated while loading");
        for (var event : expected)
            level.blockEvent(event.pos(), event.block(), event.paramA(), event.paramB());
        var actual = queue.stream().filter(e -> targets.contains(new ChunkPos(e.pos()))).toList();
        if (!actual.equals(expected)) throw new IOException("Block event order changed on restore");
        System.out.println("VERIFIED pending block events=" + actual.size());
    }
}
