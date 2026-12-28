package io.github.kelemiao.oleland.bridge;

import io.github.kelemiao.oleland.bridge.mixin.PlayerTeleportAccessor;
import io.github.kelemiao.oleland.kernel.execution.ChunkBatch;
import io.github.kelemiao.oleland.kernel.execution.FrozenSession;
import io.github.kelemiao.oleland.kernel.execution.PlayerSnapshot;
import io.github.kelemiao.oleland.kernel.execution.PlayerSnapshot.Observation;
import io.github.kelemiao.oleland.kernel.execution.PlayerSnapshot.Status;
import java.io.*;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import net.fabricmc.fabric.api.networking.v1.ServerConfigurationConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.SharedConstants;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetHeldSlotPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerConfigurationPacketListenerImpl;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.ItemStackWithSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;

/** One diagnostic login in a newly staged overworld. World access stays on the server thread. */
final class FabricPlayerTransfer {
    private final MinecraftServer server;
    private final UUID profile;
    private ServerGamePacketListenerImpl connection;
    private boolean verified;
    private final boolean combined;
    private final List<ChunkBatch.Position> required;
    private Status status = Status.WAITING;
    private PlayerSnapshot initial;
    private List<ItemStackWithSlot> items;
    private CompoundTag expectedInventory;
    private FabricChunkIO.Imported expectedWorld;

    FabricPlayerTransfer(MinecraftServer server, UUID profile, PlayerSnapshot input, boolean combined,
                         ChunkBatch terrain) throws IOException {
        this.server = server;
        this.combined = combined;
        required = terrain == null ? List.of() : terrain.frames().stream()
                .map(f -> new ChunkBatch.Position(f.x(), f.z())).toList();
        this.profile = profile;
        this.initial = input;
        if (initial != null) items = decode(initial.inventory());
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
                if (initial != null) restore(handler.player);
            } catch (IOException | RuntimeException invalid) {
                reject(handler);
            } finally {
                items = null;
            }
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, host) -> {
            if (host != server) return;
            host.execute(() -> {
                if (handler != connection) return;
                if (status != Status.REJECTED) status = Status.DEPARTED;
                connection = null;
                clearTransfer();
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

    private void reject(ServerGamePacketListenerImpl handler) {
        status = Status.REJECTED;
        clearTransfer();
        handler.disconnect(Component.literal("Player transfer rejected"));
    }

    private static List<ItemStackWithSlot> contents(Inventory inventory) {
        // Inventory.save by itself omits the equipment slots in 1.21.11.
        var result = new ArrayList<ItemStackWithSlot>();
        for (int index = 0; index < inventory.getContainerSize(); index++) {
            var stack = inventory.getItem(index);
            if (!stack.isEmpty()) result.add(new ItemStackWithSlot(index, stack));
        }
        return result;
    }

    private CompoundTag encode(List<ItemStackWithSlot> stacks) throws IOException {
        var problems = new ProblemReporter.Collector();
        var output = TagValueOutput.createWithContext(problems, server.registryAccess());
        output.putInt("DataVersion", SharedConstants.getCurrentVersion().dataVersion().version());
        var list = output.list("Inventory", ItemStackWithSlot.CODEC);
        for (var stack : stacks) list.add(stack);
        if (!problems.isEmpty()) throw new IOException("Could not serialize inventory");
        return output.buildResult();
    }

    private List<ItemStackWithSlot> decode(byte[] bytes) throws IOException {
        var in = new DataInputStream(new ByteArrayInputStream(bytes));
        var tag = NbtIo.read(in, NbtAccounter.create(4L * 1024 * 1024));
        if (in.read() != -1 || !(tag.get("Inventory") instanceof ListTag list)
                || list.size() > Inventory.INVENTORY_SIZE + Inventory.EQUIPMENT_SLOT_MAPPING.size())
            throw new IOException("Invalid inventory frame");
        var problems = new ProblemReporter.Collector();
        var input = TagValueInput.create(problems, server.registryAccess(), tag);
        var stacks = new ArrayList<ItemStackWithSlot>();
        int last = -1;
        for (var stack : input.listOrEmpty("Inventory", ItemStackWithSlot.CODEC)) {
            int index = stack.slot();
            if (index <= last || stack.stack().isEmpty()
                    || (index >= Inventory.INVENTORY_SIZE && !Inventory.EQUIPMENT_SLOT_MAPPING.containsKey(index)))
                throw new IOException("Invalid or duplicate inventory slot");
            stacks.add(stack);
            last = index;
        }
        if (!problems.isEmpty() || !tag.equals(encode(stacks))) throw new IOException("Lossy inventory data");
        expectedInventory = tag;
        return stacks;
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
        var inventory = player.getInventory();
        if (!safe(player) || !contents(inventory).isEmpty()
                || !player.level().getWorldBorder().isWithinBounds(initial.x(), initial.z()))
            throw new IOException("Not an empty frozen target");
        for (var item : items)
            if (item.slot() >= inventory.getContainerSize()) throw new IOException("Missing destination slot");
        for (var item : items) inventory.setItem(item.slot(), item.stack());
        inventory.setSelectedSlot(initial.selected());
        connection.send(new ClientboundSetHeldSlotPacket(initial.selected()));
        player.inventoryMenu.broadcastFullState();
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
            var result = FabricChunkIO.captureSession(server, positions, capture, connection.player, frame, expectedWorld);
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
        initial = null;
        expectedInventory = null;
        expectedWorld = null;
        items = null;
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
        var tag = encode(contents(inventory));
        if (tag.sizeInBytes() > PlayerSnapshot.MAX_BYTES * 4) return state(Status.UNAVAILABLE);
        var out = new ByteArrayOutputStream();
        NbtIo.write(tag, new DataOutputStream(out));
        if (out.size() > PlayerSnapshot.MAX_BYTES) return state(Status.UNAVAILABLE);
        var bytes = out.toByteArray();
        var frame = new PlayerSnapshot(profile, player.level().getGameTime(), player.getX(), player.getY(), player.getZ(),
                player.getYRot(), player.getXRot(), inventory.getSelectedSlot(), bytes);
        if (initial != null) {
            if ((combined && initial.gameTime() != frame.gameTime())
                    || initial.x() != frame.x() || initial.y() != frame.y() || initial.z() != frame.z()
                    || initial.yaw() != frame.yaw() || initial.pitch() != frame.pitch()
                    || initial.selected() != frame.selected() || !expectedInventory.equals(tag)) {
                reject(connection);
                return state(Status.REJECTED);
            }
        }
        if (!combined) confirm();
        status = Status.CAPTURED;
        return new Observation(status, frame);
    }
}
