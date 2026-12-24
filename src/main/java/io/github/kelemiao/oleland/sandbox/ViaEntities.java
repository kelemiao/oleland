package io.github.kelemiao.oleland.sandbox;

import io.github.kelemiao.oleland.mixin.session.ClientLevelAccessor;
import io.netty.channel.Channel;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.Connection;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.Blocks;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

/** Remember original IDs on the Via network thread, before the backwards filters discard them. */
public final class ViaEntities {
    private static final Map<Connection, ViaEntities> BY_WIRE = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<Object, ViaEntities> BY_USER = Collections.synchronizedMap(new WeakHashMap<>());
    private final Map<Integer, DyeColor> seats = new ConcurrentHashMap<>();

    public static ViaEntities forTracker(Object tracker) {
        try {
            Object user = tracker.getClass().getMethod("user").invoke(tracker);
            Channel channel = (Channel) user.getClass().getMethod("getChannel").invoke(user);
            Connection wire = channel == null ? null : channel.pipeline().get(Connection.class);
            if (wire == null) return null;
            ViaEntities state = BY_WIRE.computeIfAbsent(wire, ignored -> new ViaEntities());
            BY_USER.put(user, state);
            return state;
        } catch (ReflectiveOperationException | RuntimeException unsupported) {
            return null;
        }
    }

    public void add(int id) { seats.put(id, DyeColor.WHITE); }
    public void remove(int id) { seats.remove(id); }
    public void clear() { seats.clear(); }

    public static void metadata(Object user, int id, List<?> entries) {
        ViaEntities state = BY_USER.get(user);
        if (state == null || !state.seats.containsKey(id)) return;
        try {
            for (Object entry : entries) {
                if (!Integer.valueOf(8).equals(entry.getClass().getMethod("id").invoke(entry))) continue;
                Object value = entry.getClass().getMethod("getValue").invoke(entry);
                if (value instanceof Number n && n.intValue() >= 0 && n.intValue() < 16)
                    state.seats.replace(id, DyeColor.byId(n.intValue()));
            }
        } catch (ReflectiveOperationException | RuntimeException unsupported) {
            // An unfamiliar version must never stop Via from processing the original packet.
        }
    }

    /** The proxy removed the type and colour. Only accept its specific stationary, gridded
     * white-carpet representation in a world with evidence of the 26.3 registry. */
    public static DyeColor capturedColor(ClientLevel level, FallingBlockEntity block) {
        if (!block.isNoGravity()) return null;
        var exact = color(level, block.getId());
        if (exact != null) return exact;
        if (!block.getBlockState().is(Blocks.WHITE_CARPET) || block.hasCustomName()
                || block.getDeltaMovement().lengthSqr() > 1.0E-8
                || Math.abs(block.getX() - block.getBlockX() - .5) > .001
                || Math.abs(block.getZ() - block.getBlockZ() - .5) > .001) return null;
        if (level.registryAccess().lookupOrThrow(Registries.BIOME)
                .containsKey(Identifier.withDefaultNamespace("dappled_forest"))) return DyeColor.WHITE;
        return null;
    }

    public static DyeColor color(ClientLevel level, int id) {
        var listener = ((ClientLevelAccessor) level).oleland$connection();
        return listener == null ? null : color(listener.getConnection(), id);
    }

    public static DyeColor color(Connection wire, int id) {
        ViaEntities state = BY_WIRE.get(wire);
        return state == null ? null : state.seats.get(id);
    }
}
