package io.github.kelemiao.oleland.bridge;

import io.github.kelemiao.oleland.bridge.mixin.PlayerTeleportAccessor;
import io.github.kelemiao.oleland.kernel.execution.ChunkBatch;
import io.github.kelemiao.oleland.kernel.execution.FrozenSession;
import io.github.kelemiao.oleland.kernel.execution.PlayerSnapshot;
import io.github.kelemiao.oleland.kernel.nativeplay.NativePlayerData;
import io.github.kelemiao.oleland.kernel.nativeplay.NativeWorldContext;
import io.github.kelemiao.oleland.kernel.execution.WorldContext;
import io.github.kelemiao.oleland.kernel.execution.PlayerSnapshot.Observation;
import io.github.kelemiao.oleland.kernel.execution.PlayerSnapshot.Status;
import java.io.*;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import net.fabricmc.fabric.api.networking.v1.ServerConfigurationConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetHeldSlotPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerConfigurationPacketListenerImpl;
import net.minecraft.server.network.ServerGamePacketListenerImpl;

/** One diagnostic login in a newly staged overworld. World access stays on the server thread. */
final class FabricPlayerTransfer {
    private final MinecraftServer server;
    private final UUID profile;
    private ServerGamePacketListenerImpl connection;
    private boolean verified;
    private final boolean combined,worldContext,strictAdmission;
    private byte[] lastObservation;
    private long admissionDeadline;
    private WorldContext expectedContext;
    private final List<ChunkBatch.Position> required;
    private Status status = Status.WAITING;
    private PlayerSnapshot initial;
    private NativePlayerData.Decoded expectedPlayer;
    private FabricChunkIO.Imported expectedWorld;

    FabricPlayerTransfer(MinecraftServer server, UUID profile, PlayerSnapshot input, boolean combined,
                         ChunkBatch terrain,boolean worldContext,WorldContext expectedContext,boolean strictAdmission) throws IOException {
        this.server = server;
        this.strictAdmission=strictAdmission;
        if(strictAdmission){
            if(input!=null||combined||terrain!=null||worldContext)throw new IOException("Strict admission requires native saved-player mode");
            PlayerTransferHold.fence(profile);
        }
        this.combined = combined;
        this.worldContext=worldContext;
        this.expectedContext=expectedContext;
        if((worldContext&&!combined)||(input!=null&&worldContext!=(expectedContext!=null))||(input==null&&expectedContext!=null))
            throw new IOException("World context and native handoff mode differ");
        required = terrain == null ? List.of() : terrain.frames().stream()
                .map(f -> new ChunkBatch.Position(f.x(), f.z())).toList();
        this.profile = profile;
        this.initial = input;
        if (initial != null) expectedPlayer = NativePlayerData.decode(initial.inventory(), server.registryAccess());
        // Fabric may call configuration handlers on a network thread. Give only the first
        // matching connection the opportunity to reach PLAY, even after a disconnect.
        var admission = new AtomicReference<ServerConfigurationPacketListenerImpl>();
        ServerConfigurationConnectionEvents.CONFIGURE.register((handler, host) -> {
            if (host == server && (!profile.equals(handler.getOwner().id()) || !admission.compareAndSet(null, handler)))
                handler.disconnect(Component.literal("Player probe not available"));
        });
        ServerConfigurationConnectionEvents.DISCONNECT.register((handler, host) -> {
            if (host != server || admission.get() != handler) return;
            host.execute(() -> {
                if (status == Status.WAITING) status = Status.DEPARTED;
            });
        });
        ServerPlayConnectionEvents.JOIN.register((handler, sender, host) -> {
            if (host != server) return;
            if (!FabricBridge.ready || !profile.equals(handler.player.getUUID()) || status != Status.WAITING) {
                handler.disconnect(Component.literal("Player probe not available"));
                return;
            }
            if (!(handler.getRemoteAddress() instanceof InetSocketAddress address)
                    || !address.getAddress().isLoopbackAddress()) {
                reject(handler);
                return;
            }
            connection = handler;
            status = Status.SYNCING;
            try {
                PlayerTransferHold.begin(handler.player);
                if(strictAdmission)admissionDeadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(30);
                if (initial != null) restore(handler.player);
            } catch (IOException | RuntimeException invalid) {
                reject(handler);
            }
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, host) -> {
            if (host != server) return;
            host.execute(() -> {
                if (handler != connection) return;
                if (status != Status.REJECTED) status = Status.DEPARTED;
                clearTransfer();
                connection = null;
            });
        });
    }

    void expectWorld(FabricChunkIO.Imported world) {
        if (!combined || initial == null || world == null) throw new IllegalStateException("Unexpected world");
        expectedWorld = world;
    }

    boolean canAdvance() {
        return verified && status != Status.DEPARTED && status != Status.REJECTED
                && connection != null && connection.isAcceptingMessages();
    }

    void expireAdmission(){
        if(strictAdmission&&!verified&&admissionDeadline!=0&&System.nanoTime()-admissionDeadline>=0){
            admissionDeadline=0;
            if(connection!=null)reject(connection);
            server.halt(false);
        }
    }

    /** Authenticated receipt has to refer to the same last-observed, native current
     * held player and identical frame, not simply the selected UUID or a client claim. */
    boolean approve(byte[] receipt){
        if(!strictAdmission||!server.isSameThread()||verified||connection==null||status!=Status.CAPTURED
                ||admissionDeadline==0||System.nanoTime()-admissionDeadline>=0||lastObservation==null
                ||!java.security.MessageDigest.isEqual(lastObservation,receipt)){
            if(strictAdmission&&connection!=null)reject(connection);
            return false;
        }
        var fresh=observe();
        if(fresh.status()!=Status.CAPTURED||!java.security.MessageDigest.isEqual(receipt,fresh.snapshot().receipt())){
            reject(connection);return false;
        }
        confirm();admissionDeadline=0;lastObservation=null;
        PlayerTransferHold.admit(profile);
        return true;
    }

    private void reject(ServerGamePacketListenerImpl handler) {
        status = Status.REJECTED;
        clearTransfer();
        handler.disconnect(Component.literal("Player transfer rejected"));
    }

    private boolean safe(ServerPlayer player) {
        var clock = server.tickRateManager();
        return server.isSameThread() && clock.isFrozen() && !clock.isSteppingForward()
                && player.level() == server.overworld() && !player.level().isHandlingTick()
                && player.isAlive() && !player.isRemoved() && !player.isChangingDimension()
                && !player.isPassenger() && !player.isVehicle() && !player.isSleeping()
                && player.containerMenu == player.inventoryMenu && player.inventoryMenu.getCarried().isEmpty()
                && player.inventoryMenu.getCraftSlots().isEmpty();
    }

    private void restore(ServerPlayer player) throws IOException {
        if (!safe(player) || !player.level().getWorldBorder().isWithinBounds(initial.x(), initial.z()))
            throw new IOException("Not an empty frozen target");
        NativePlayerData.restore(player, expectedPlayer);
        player.getInventory().setSelectedSlot(initial.selected());
        connection.send(new ClientboundSetHeldSlotPacket(initial.selected()));
        player.inventoryMenu.broadcastFullState();
        NativePlayerData.synchronize(player);
        connection.teleport(initial.x(), initial.y(), initial.z(), initial.yaw(), initial.pitch());
    }

    private Observation state(Status next) {
        status = next;
        return new Observation(next, null);
    }

    Observation observe() {
        try {
            return readPlayer();
        } catch (IOException | IllegalArgumentException failure) {
            if (initial != null) {
                reject(connection);
                return state(Status.REJECTED);
            }
            return state(Status.UNAVAILABLE);
        }
    }

    /** A frozen world can still process player packets. Never yield the server thread between reads. */
    FrozenSession capture(List<ChunkBatch.Position> positions, FabricChunkIO.Capture capture) {
        if (!combined || (!verified && !required.isEmpty() && !positions.equals(required))) return null;
        var frame = observe().snapshot();
        if (frame == null) return null;
        try {
            if (initial != null && expectedWorld == null) return null;
            var context=worldContext?NativeWorldContext.capture(server.overworld()):null;
            if(expectedContext!=null&&!expectedContext.equals(context))throw new IOException("World context drift during native login");
            var result = FabricChunkIO.captureSession(server, positions, capture, connection.player, frame, expectedWorld,context);
            if (result == null || !connection.isAcceptingMessages()) return null;
            confirm();
            return result;
        } catch (IOException | IllegalArgumentException unavailable) {
            if (initial != null) reject(connection);
            return null;
        }
    }

    private void confirm() {
        clearTransfer();
        verified = true;
    }

    private void clearTransfer() {
        if(connection!=null)PlayerTransferHold.release(connection.player);
        initial = null;
        expectedPlayer = null;
        expectedWorld = null;
        expectedContext=null;
    }

    private Observation readPlayer() throws IOException {
        if (!server.isSameThread()) throw new IllegalStateException("Player read outside simulation thread");
        if (status == Status.REJECTED || status == Status.DEPARTED) return new Observation(status, null);
        if (connection == null) return state(status == Status.WAITING ? Status.WAITING : Status.DEPARTED);
        var player = connection.player;
        if (!connection.isAcceptingMessages() || player.hasDisconnected()
                || server.getPlayerList().getPlayer(profile) != player) return state(Status.DEPARTED);
        if (!connection.hasClientLoaded() || ((PlayerTeleportAccessor) connection).olelandBridge$pendingTeleport() != null)
            return state(Status.SYNCING);
        if (!safe(player)) return state(Status.UNAVAILABLE);
        var inventory = player.getInventory();
        var tag = NativePlayerData.captureTag(player);
        var bytes = NativePlayerData.bytes(tag);
        var frame = new PlayerSnapshot(profile, player.level().getGameTime(), player.getX(), player.getY(), player.getZ(),
                player.getYRot(), player.getXRot(), inventory.getSelectedSlot(), bytes);
        if (initial != null) {
            if ((combined && initial.gameTime() != frame.gameTime())
                    || initial.x() != frame.x() || initial.y() != frame.y() || initial.z() != frame.z()
                    || initial.yaw() != frame.yaw() || initial.pitch() != frame.pitch()
                    || initial.selected() != frame.selected() || !NativePlayerData.matches(expectedPlayer,tag)) {
                reject(connection);
                return state(Status.REJECTED);
            }
        }
        if(strictAdmission&&!verified)lastObservation=frame.receipt();
        else if (!combined) confirm();
        status = Status.CAPTURED;
        return new Observation(status, frame);
    }
}
