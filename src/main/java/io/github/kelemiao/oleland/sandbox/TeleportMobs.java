package io.github.kelemiao.oleland.sandbox;

import io.github.kelemiao.oleland.OlelandClient;
import io.github.kelemiao.oleland.snapshot.WorldSnapshot;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundSetEquipmentPacket;
import net.minecraft.network.protocol.game.ClientboundUpdateAttributesPacket;
import net.minecraft.network.protocol.game.ClientboundUpdateMobEffectPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

// Collect the initial tracking bundle without playing it into the live client. The normal
// deferred queue still owns the original packets for the return to the remote world.
final class TeleportMobs {
    private final Map<Integer, Arrival> pending = new LinkedHashMap<>();
    private final Set<UUID> imported = new HashSet<>(); // sandbox server thread after takeover

    static final class Arrival {
        final ClientboundAddEntityPacket spawn;
        final List<Packet<?>> updates = new ArrayList<>();
        Arrival(ClientboundAddEntityPacket spawn) {
            this.spawn = spawn;
        }
    }

    // Seed once at takeover. Unloaded and locally killed mobs must not respawn on a return trip.
    void rememberInitial(EntityMirrors originals) {
        originals.rememberMobs(imported::add);
    }

    void reset() { pending.clear(); }
    boolean empty() { return pending.isEmpty(); }

    void observe(Packet<?> packet, int x, int z, int radius) {
        if (packet instanceof ClientboundBundlePacket bundle) {
            for (var child : bundle.subPackets()) observe(child, x, z, radius);
        } else if (packet instanceof ClientboundAddEntityPacket add) {
            pending.remove(add.getId());
            if (add.getType() != EntityType.PLAYER && net.minecraft.world.entity.ai.attributes.DefaultAttributes.hasSupplier(add.getType())
                    && Math.abs(chunk(add.getX()) - x) <= radius && Math.abs(chunk(add.getZ()) - z) <= radius) {
                pending.put(add.getId(), new Arrival(add));
            }
        } else if (packet instanceof ClientboundRemoveEntitiesPacket remove) {
            for (int id : remove.getEntityIds()) pending.remove(id);
        } else {
            int id;
            if (packet instanceof ClientboundSetEntityDataPacket data) id = data.id();
            else if (packet instanceof ClientboundSetEquipmentPacket gear) id = gear.getEntity();
            else if (packet instanceof ClientboundUpdateAttributesPacket stats) id = stats.getEntityId();
            else if (packet instanceof ClientboundUpdateMobEffectPacket effect) id = effect.getEntityId();
            else return;
            Arrival arrival = pending.get(id);
            if (arrival != null) arrival.updates.add(packet);
        }
    }

    private static int chunk(double pos) { return (int) Math.floor(pos) >> 4; }

    List<Arrival> ready(WorldSnapshot snapshot) {
        List<Arrival> batch = new ArrayList<>();
        var it = pending.values().iterator();
        while (it.hasNext() && batch.size() < 64) {
            Arrival arrival = it.next();
            var add = arrival.spawn;
            if (snapshot.hasChunk(chunk(add.getX()), chunk(add.getZ()))) {
                batch.add(arrival);
                it.remove();
            }
        }
        return batch;
    }

    void spawn(List<Arrival> batch, ServerLevel level, RegistryAccess remote) {
        var terms = new SandboxTerms(remote, level.registryAccess());
        int count = 0;
        for (Arrival arrival : batch) {
            var add = arrival.spawn;
            try {
                if (imported.contains(add.getUUID()) || level.getEntity(add.getUUID()) != null) continue;
                if (!(add.getType().create(level, EntitySpawnReason.LOAD) instanceof Mob mob)) continue;
                // Use a fresh sandbox ID so undo removes this copy before real packets replay.
                int localId = mob.getId();
                mob.recreateFromPacket(add);
                mob.setId(localId);
                for (Packet<?> update : arrival.updates) {
                    if (update instanceof ClientboundUpdateAttributesPacket stats) {
                        for (var value : stats.getValues()) {
                            var attr = mob.getAttribute(value.attribute());
                            if (attr == null) continue;
                            attr.setBaseValue(value.base());
                            attr.removeModifiers();
                            value.modifiers().forEach(attr::addTransientModifier);
                        }
                    } else if (update instanceof ClientboundSetEntityDataPacket data) {
                        mob.getEntityData().assignValues(EntityMirrors.saidIn(data.packedItems(), terms));
                    } else if (update instanceof ClientboundSetEquipmentPacket gear) {
                        for (var slot : gear.getSlots()) mob.setItemSlot(slot.getFirst(), terms.stack(slot.getSecond()));
                    } else if (update instanceof ClientboundUpdateMobEffectPacket effect) {
                        terms.entry(effect.getEffect()).ifPresent(type -> mob.addEffect(new MobEffectInstance(type,
                                effect.getEffectDurationTicks(), effect.getEffectAmplifier(), effect.isEffectAmbient(),
                                effect.isEffectVisible(), effect.effectShowsIcon())));
                    }
                }
                if (level.addFreshEntity(mob)) {
                    imported.add(add.getUUID());
                    count++;
                }
            } catch (RuntimeException failure) {
                OlelandClient.LOGGER.warn("Sandbox: failed to import teleport mob {}", add.getType(), failure);
            }
        }
        if (count > 0) OlelandClient.LOGGER.info("Sandbox: imported {} mobs at teleport destination", count);
    }
}
