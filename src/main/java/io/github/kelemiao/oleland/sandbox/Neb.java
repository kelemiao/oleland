package io.github.kelemiao.oleland.sandbox;

import io.github.kelemiao.oleland.OlelandClient;
import net.minecraft.client.Minecraft;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.game.ClientGamePacketListener;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

/**
 * NotEnoughBandwidth (NEB) wraps several clientbound packets and packs them into one compressed custom
 * payload, a stateful zstd stream per connection. Its client receiver hands the packets it takes out
 * straight to {@code connection.getPacketListener()}, and {@code connection} there is the game's player
 * listener, whose connection is the real server's. While the sandbox is in charge, letting it do that
 * has two effects: every world packet of the real server reaches the real listener directly instead of
 * going through {@link SandboxSession#dispatch}, and a keep-alive packed in the same payload is never
 * answered, so the real server drops the player about half a minute later. The wrapper itself is also
 * not something the sandbox's server can read: its zstd context is not the real connection's, so every
 * forwarded wrapper fails to decompress with "No error detected".
 *
 * <p>So while a sandbox session is using a listener, a NEB aggregation payload is taken apart here,
 * using NEB's own decoder (found by reflection: NEB is an optional mod) and the real connection's zstd
 * context. Its members are handed to {@link SandboxSession#dispatch} as if they had come straight out
 * of the connection, so keep-alives are answered, time is noted, and everything the real world sends
 * is kept to be handed over on leaving. The wrapper is consumed and never shown again.
 */
final class Neb {
    private static final String NEB_NAMESPACE = "neb:";
    private static final String AGGREGATION = "neb:packet_aggregation_packet";
    private static final String INDEX_SYNC = "neb:index_sync";
    private static final String CACHE_MANAGER = "cn.ussshenzhou.notenoughbandwidth.chunkcache.ChunkCacheManager";
    private static volatile boolean logged;
    /** The real server's NEB cache id, heard in its index sync, and the real connection it was heard on. */
    private static volatile String realServerId;
    private static volatile Connection realServer;
    private static volatile boolean cacheLookupFailed;

    private Neb() {
    }

    /** Whether a clientbound payload is NEB's aggregation wrapper. */
    static boolean isAggregation(CustomPacketPayload payload) {
        if (payload == null) {
            return false;
        }
        try {
            return AGGREGATION.equals(payload.type().id().toString());
        } catch (RuntimeException | LinkageError notNeb) {
            return false;
        }
    }

    /** Whether a packet being sent is NEB's aggregation wrapper made for this connection. */
    static boolean isAggregationPacket(Packet<?> packet) {
        return packet instanceof ServerboundCustomPayloadPacket custom && isAggregation(custom.payload());
    }

    /** Whether a clientbound payload belongs to NEB at all. */
    static boolean isNebPayload(CustomPacketPayload payload) {
        if (payload == null) {
            return false;
        }
        try {
            return payload.type().id().toString().startsWith(NEB_NAMESPACE);
        } catch (RuntimeException | LinkageError notNeb) {
            return false;
        }
    }

    /**
     * Notes the real server's chunk cache id when NEB's index sync arrives on the game's own listener.
     * The sandbox's connection sends one too (from its own server), and it is ignored: NEB's client
     * handlers use {@code context.player().connection.connection}, which while a sandbox is open is
     * still the real connection, so the sandbox's handshake must never be shown to them.
     */
    static void observe(PacketListener listener, Packet<?> packet) {
        if (!(packet instanceof ClientboundCustomPayloadPacket custom)) {
            return;
        }
        try {
            if (!isNebPayload(custom.payload()) || !INDEX_SYNC.equals(custom.payload().type().id().toString())) {
                return;
            }
            Minecraft minecraft = Minecraft.getInstance();
            if (minecraft == null || listener != minecraft.getConnection()) {
                return;
            }
            Object id = custom.payload().getClass().getMethod("serverId").invoke(custom.payload());
            Connection connection = SandboxSession.ownerOf(listener);
            if (id instanceof String serverId && !serverId.isEmpty() && connection != null) {
                realServerId = serverId;
                realServer = connection;
            }
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // Not the NEB build this knows: its chunk cache is simply left to itself.
        }
    }

    /**
     * NEB's client INIT and DISCONNECT handlers close its one client chunk cache database whenever
     * any play connection opens or closes, and the sandbox's memory connection does both. The real
     * server still believes the client has the chunks in its manifest; reopened here with the real
     * server's id on the next tick, the cache is there for the real connection again.
     */
    static void eachTick() {
        if (realServerId == null || cacheLookupFailed) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null || minecraft.player == null || minecraft.level == null
                || minecraft.getConnection() == null || minecraft.getConnection().getConnection() != realServer) {
            return;
        }
        Connection connection = realServer;
        if (connection == null || !connection.isConnected()) {
            return;
        }
        try {
            Class<?> manager = Class.forName(CACHE_MANAGER);
            if (Boolean.TRUE.equals(manager.getMethod("isClientEnabled").invoke(null))) {
                return;
            }
            manager.getMethod("onClientConnect", String.class).invoke(null, realServerId);
            OlelandClient.LOGGER.info("Sandbox: NEB's chunk cache of the real server is opened again after the sandbox's connection closed it");
        } catch (ClassNotFoundException absent) {
            cacheLookupFailed = true;
        } catch (ReflectiveOperationException | RuntimeException failed) {
            cacheLookupFailed = true;
            OlelandClient.LOGGER.warn("Sandbox: NEB's chunk cache of the real server could not be opened again", failed);
        }
    }

    /**
     * Takes a clientbound NEB aggregation payload apart and routes each packet in it through
     * {@link SandboxSession#dispatch}. Called on the client thread, as the wrapper itself arrives.
     *
     * @return whether it was handled here; false if this is not a NEB payload Oleland can call
     */
    static boolean hear(SandboxSession session, PacketListener listener, CustomPacketPayload payload) {
        Connection connection = SandboxSession.ownerOf(listener);
        if (!(connection instanceof SandboxSession.Wire wire)) {
            return false;
        }
        Method handle;
        try {
            handle = payload.getClass().getMethod("handle", Connection.class);
            handle.setAccessible(true);
        } catch (ReflectiveOperationException | RuntimeException notThisNeb) {
            return false;
        }
        if (!logged) {
            logged = true;
            OlelandClient.LOGGER.info("Sandbox: NEB's aggregation payloads are taken apart here, so the real server still hears its keep-alives and the sandbox reads none of its compressed stream");
        }
        PacketListener wireListener = wire.oleland$packetListener();
        PacketListener takingApart = takingApart(listener);
        return SandboxSession.decodeSourceAggregation(session, listener, connection, takingApart, () -> {
            wire.oleland$packetListener(takingApart);
            try {
                handle.invoke(payload, connection);
            } catch (InvocationTargetException failure) {
                OlelandClient.LOGGER.error("Sandbox: a NEB aggregation payload of the real server could not be taken apart", failure.getCause());
            } catch (ReflectiveOperationException | RuntimeException failure) {
                OlelandClient.LOGGER.warn("Sandbox: a NEB aggregation payload of the real server was left alone", failure);
            } finally {
                // A packet in it may have started a configuration, which sets a listener of its own.
                // Only put the previous listener back if the EXACT scoped proxy is still installed.
                if (wire.oleland$packetListener() == takingApart) {
                    wire.oleland$packetListener(wireListener);
                }
            }
        });
    }

    /** A listener that hands each packet NEB takes out to {@code real} through the sandbox's dispatch. */
    private static PacketListener takingApart(PacketListener real) {
        InvocationHandler handler = (proxy, method, args) -> {
            Object argument = args != null && args.length == 1 ? args[0] : null;
            // A packet handler is the one-argument method that takes a packet and returns nothing.
            // Its name is remapped in production (method_...), so it cannot be recognised by name.
            if (argument instanceof Packet<?> packet && method.getReturnType() == void.class) {
                SandboxSession.dispatch(real, packet, () -> invoke(real, method, args));
                return null;
            }
            try {
                return method.invoke(real, args);
            } catch (InvocationTargetException thrown) {
                throw thrown.getCause();
            }
        };
        return (PacketListener) Proxy.newProxyInstance(ClientGamePacketListener.class.getClassLoader(),
                new Class<?>[]{ClientGamePacketListener.class}, handler);
    }

    private static void invoke(PacketListener real, Method method, Object[] args) {
        try {
            method.invoke(real, args);
        } catch (InvocationTargetException thrown) {
            Throwable cause = thrown.getCause();
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            if (cause instanceof Error error) {
                throw error;
            }
            throw new RuntimeException(cause);
        } catch (IllegalAccessException inaccessible) {
            throw new RuntimeException(inaccessible);
        }
    }
}
