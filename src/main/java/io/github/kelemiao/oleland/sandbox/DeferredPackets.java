package io.github.kelemiao.oleland.sandbox;

import io.github.kelemiao.oleland.mixin.session.MoveEntityPacketAccessor;
import io.github.kelemiao.oleland.mixin.session.RotateHeadPacketAccessor;
import io.github.kelemiao.oleland.mixin.session.SectionBlocksUpdatePacketAccessor;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundEntityPositionSyncPacket;
import net.minecraft.network.protocol.game.ClientboundForgetLevelChunkPacket;
import net.minecraft.network.protocol.game.ClientboundLightUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundMoveEntityPacket;
import net.minecraft.network.protocol.game.ClientboundMoveVehiclePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerRotationPacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.network.protocol.game.ClientboundRotateHeadPacket;
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityLinkPacket;
import net.minecraft.network.protocol.game.ClientboundSetEquipmentPacket;
import net.minecraft.network.protocol.game.ClientboundSetPassengersPacket;
import net.minecraft.network.protocol.game.ClientboundSetTimePacket;
import net.minecraft.network.protocol.game.ClientboundTeleportEntityPacket;
import net.minecraft.network.protocol.game.ClientboundUpdateAttributesPacket;
import net.minecraft.network.protocol.game.ClientboundUpdateMobEffectPacket;
import net.minecraft.network.syncher.SynchedEntityData;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * What the real server sent while the sandbox was on: kept in the order it came, and handed to the
 * client when the player is back, so that the real world is then as the server knows it.
 *
 * <p>Packets that only say where something is now stand in for the ones before them: of an entity's
 * movements only the latest is kept. The list stays short however long the sandbox is open, and nothing
 * is lost, because a movement that was not the latest no longer says where the entity is. What an entity
 * looks like is merged instead, value by value, since each such packet carries only what changed.
 *
 * <p>Nothing is ever taken out of the order: an entry whose packet has been superseded, or whose entity
 * is gone, only stops counting. That keeps every entry where it was put, which is what makes replacing
 * one a matter of looking it up.
 *
 * <p>Used on the client thread only.
 */
final class DeferredPackets {
    /** One packet and where it came in the order. Its packet changes when a later one takes its place. */
    private static final class Entry {
        final Object key;
        Packet<?> packet;
        boolean counts = true;

        Entry(Object key, Packet<?> packet) {
            this.key = key;
            this.packet = packet;
        }
    }

    private static final Object TIME = List.of("time");
    private static final Object VEHICLE = List.of("vehicle");
    private static final Object LOOK = List.of("look");
    /** What a removal ends, by entity: every kind of packet that says something about one entity. */
    private static final List<String> PER_ENTITY = List.of(
            "move", "sync", "teleport", "head", "data", "equipment", "attributes", "passengers", "link");
    /** What a chunk that is sent again makes true on its own. */
    private static final List<String> PER_CHUNK = List.of("light", "block", "section");

    private final List<Entry> order = new ArrayList<>();
    private final Map<Object, Entry> latest = new HashMap<>();
    /** What came in from the real server in all, those that replaced others included. */
    private int received;

    /** How many packets came in since the sandbox opened. */
    int received() {
        return received;
    }

    /** How many are kept to be handed over, those replaced left out. */
    int size() {
        int counting = 0;
        for (Entry entry : order) {
            if (entry.counts) {
                counting++;
            }
        }
        return counting;
    }

    /** How many block updates are kept for {@code pos}; for the self-test. */
    int blockUpdatesAt(BlockPos pos) {
        int count = 0;
        for (Entry entry : order) {
            if (entry.counts && entry.packet instanceof ClientboundBlockUpdatePacket update && update.getPos().equals(pos)) {
                count++;
            }
        }
        return count;
    }

    /** Keeps a packet, where it came, unless a later one is to take its place. */
    void keep(Packet<?> packet) {
        received++;
        Object key = keyOf(packet);
        if (key == null) {
            order.add(new Entry(null, packet));
            return;
        }
        Entry before = latest.get(key);
        if (before == null) {
            Entry entry = new Entry(key, packet);
            latest.put(key, entry);
            order.add(entry);
        } else if (packet instanceof ClientboundSetEntityDataPacket data) {
            before.packet = merged((ClientboundSetEntityDataPacket) before.packet, data);
        } else {
            before.packet = packet;
        }
    }

    /** What the two packets say together: the values of the later one over those of the earlier. */
    private static ClientboundSetEntityDataPacket merged(ClientboundSetEntityDataPacket before, ClientboundSetEntityDataPacket after) {
        Map<Integer, SynchedEntityData.DataValue<?>> values = new LinkedHashMap<>();
        for (SynchedEntityData.DataValue<?> value : before.packedItems()) {
            values.put(value.id(), value);
        }
        for (SynchedEntityData.DataValue<?> value : after.packedItems()) {
            values.put(value.id(), value);
        }
        return new ClientboundSetEntityDataPacket(after.id(), List.copyOf(values.values()));
    }

    /**
     * Forgets an entity the real server's spawning of which was already shown to the screen while the
     * sandbox was in charge (another player joining or coming into view): replaying it on leaving would
     * add the same entity a second time. Call after {@link #keep} has taken the spawn packet.
     */
    void forgetAddedEntity(int id) {
        for (Entry entry : order) {
            if (entry.counts && entry.packet instanceof net.minecraft.network.protocol.game.ClientboundAddEntityPacket added
                    && added.getId() == id) {
                entry.counts = false;
            }
        }
    }

    /**
     * Takes an entity out of removals kept for the way back, because the real server has just spawned
     * it again and that spawn was already shown now. A later removal still keeps its place and is
     * replayed; only the older one that the new spawn superseded is dropped.
     */
    void forgetRemoveEntities(int id) {
        for (Entry entry : order) {
            if (!entry.counts || !(entry.packet instanceof ClientboundRemoveEntitiesPacket removed)
                    || !removed.getEntityIds().contains(id)) {
                continue;
            }
            it.unimi.dsi.fastutil.ints.IntList left = new it.unimi.dsi.fastutil.ints.IntArrayList();
            for (int other : removed.getEntityIds()) {
                if (other != id) {
                    left.add(other);
                }
            }
            if (left.isEmpty()) {
                entry.counts = false;
            } else {
                entry.packet = new ClientboundRemoveEntitiesPacket(left);
            }
        }
    }

    /** Forgets what was kept for entities that are gone: it would bring them back. */
    static void forgetEntities(DeferredPackets queue, ClientboundRemoveEntitiesPacket packet) {
        for (int id : packet.getEntityIds()) {
            for (String kind : PER_ENTITY) {
                queue.forget(List.of(kind, id));
            }
        }
    }

    /** Forgets what was kept for a chunk the server sent again as a whole. */
    static void forgetChunk(DeferredPackets queue, ClientboundForgetLevelChunkPacket packet) {
        int chunkX = packet.pos().x;
        int chunkZ = packet.pos().z;
        for (Entry entry : queue.order) {
            if (!entry.counts) {
                continue;
            }
            if (entry.packet instanceof ClientboundBlockUpdatePacket update) {
                if (inChunk(update.getPos().getX(), update.getPos().getZ(), chunkX, chunkZ)) {
                    queue.forget(entry.key);
                }
            } else if (entry.packet instanceof ClientboundSectionBlocksUpdatePacket section) {
                SectionPos sectionPos = ((SectionBlocksUpdatePacketAccessor) section).oleland$sectionPos();
                if (inChunk(sectionPos.getX(), sectionPos.getZ(), chunkX, chunkZ)) {
                    queue.forget(entry.key);
                }
            }
        }
        queue.forget(List.of("light", chunkX, chunkZ));
    }

    private static boolean inChunk(int blockX, int blockZ, int chunkX, int chunkZ) {
        return (blockX >> 4) == chunkX && (blockZ >> 4) == chunkZ;
    }

    private void forget(Object key) {
        Entry entry = latest.remove(key);
        if (entry != null) {
            entry.counts = false;
        }
    }

    /** Hands everything that is kept to {@code handle}, oldest first. */
    void replay(Consumer<Packet<?>> handle) {
        for (Entry entry : order) {
            if (entry.counts) {
                handle.accept(entry.packet);
            }
        }
    }

    void clear() {
        order.clear();
        latest.clear();
    }

    /**
     * What a packet is the latest word on, or {@code null} if every one of its kind has to be kept. Two
     * packets with the same key say the same thing about the same thing, and the later one is the truth.
     */
    private static Object keyOf(Packet<?> packet) {
        if (packet instanceof ClientboundMoveEntityPacket move) {
            return List.of("move", ((MoveEntityPacketAccessor) move).oleland$entityId());
        }
        if (packet instanceof ClientboundEntityPositionSyncPacket sync) {
            return List.of("sync", sync.id());
        }
        if (packet instanceof ClientboundTeleportEntityPacket teleport) {
            return List.of("teleport", teleport.id());
        }
        if (packet instanceof ClientboundRotateHeadPacket head) {
            return List.of("head", ((RotateHeadPacketAccessor) head).oleland$entityId());
        }
        if (packet instanceof ClientboundSetEntityDataPacket data) {
            return List.of("data", data.id());
        }
        if (packet instanceof ClientboundSetEquipmentPacket equipment) {
            return List.of("equipment", equipment.getEntity());
        }
        if (packet instanceof ClientboundUpdateAttributesPacket attributes) {
            return List.of("attributes", attributes.getEntityId());
        }
        if (packet instanceof ClientboundSetPassengersPacket passengers) {
            return List.of("passengers", passengers.getVehicle());
        }
        if (packet instanceof ClientboundSetEntityLinkPacket link) {
            return List.of("link", link.getSourceId());
        }
        if (packet instanceof ClientboundUpdateMobEffectPacket effect) {
            return List.of("effect", effect.getEntityId(), effect.getEffect().getRegisteredName());
        }
        if (packet instanceof ClientboundSetTimePacket) {
            return TIME;
        }
        if (packet instanceof ClientboundMoveVehiclePacket) {
            return VEHICLE;
        }
        if (packet instanceof ClientboundPlayerRotationPacket) {
            return LOOK;
        }
        if (packet instanceof ClientboundLightUpdatePacket light) {
            return List.of("light", light.getX(), light.getZ());
        }
        if (packet instanceof ClientboundBlockUpdatePacket block) {
            return List.of("block", block.getPos());
        }
        if (packet instanceof ClientboundSectionBlocksUpdatePacket section) {
            return List.of("section", ((SectionBlocksUpdatePacketAccessor) section).oleland$sectionPos());
        }
        return null;
    }
}
