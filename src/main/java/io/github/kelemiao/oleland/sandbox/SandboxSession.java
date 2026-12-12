package io.github.kelemiao.oleland.sandbox;

import io.github.kelemiao.oleland.OlelandClient;
import io.github.kelemiao.oleland.mixin.session.ClientPacketListenerAccessor;
import io.github.kelemiao.oleland.mixin.session.EntityAccessor;
import io.github.kelemiao.oleland.mixin.session.LocalPlayerInputAccessor;
import io.github.kelemiao.oleland.mixin.session.MoveEntityPacketAccessor;
import io.github.kelemiao.oleland.mixin.session.RotateHeadPacketAccessor;
import io.github.kelemiao.oleland.snapshot.WorldSnapshot;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl;
import net.minecraft.client.multiplayer.ClientHandshakePacketListenerImpl;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.LevelLoadTracker;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.network.Connection;
import net.minecraft.network.DisconnectionDetails;
import net.minecraft.network.PacketListener;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import com.mojang.serialization.JsonOps;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.LastSeenMessages;
import net.minecraft.network.protocol.common.ClientboundKeepAlivePacket;
import net.minecraft.network.protocol.common.ClientboundPingPacket;
import net.minecraft.network.protocol.common.ClientboundTransferPacket;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundEntityPositionSyncPacket;
import net.minecraft.network.protocol.game.ClientboundForgetLevelChunkPacket;
import net.minecraft.network.protocol.game.ClientboundGameEventPacket;
import net.minecraft.network.protocol.game.ClientboundLightUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.network.protocol.game.ClientboundLoginPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.network.protocol.game.ClientboundRespawnPacket;
import net.minecraft.network.protocol.game.ClientboundRotateHeadPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityLinkPacket;
import net.minecraft.network.protocol.game.ClientboundSetEquipmentPacket;
import net.minecraft.network.protocol.game.ClientboundSetPassengersPacket;
import net.minecraft.network.protocol.game.ClientboundStartConfigurationPacket;
import net.minecraft.network.protocol.game.ClientboundTeleportEntityPacket;
import net.minecraft.network.protocol.game.ClientboundUpdateAttributesPacket;
import net.minecraft.network.protocol.game.ClientboundUpdateMobEffectPacket;
import net.minecraft.network.protocol.common.ServerboundKeepAlivePacket;
import net.minecraft.network.protocol.common.ServerboundPongPacket;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
import net.minecraft.network.protocol.game.ServerboundChatCommandPacket;
import net.minecraft.network.protocol.game.ServerboundChatPacket;
import net.minecraft.network.protocol.game.ServerboundClientTickEndPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerInputPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.network.protocol.game.ServerboundSetCreativeModeSlotPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.network.protocol.login.ServerboundHelloPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.storage.LevelData;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.dimension.BuiltinDimensionTypes;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.phys.Vec3;

import java.lang.ref.WeakReference;
import java.net.SocketAddress;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.WeakHashMap;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * One open sandbox: the local server takes the real one's place at the client's end of the connection.
 *
 * <p>Nothing of the client is swapped. The world, the player, the game mode's object and the renderer's
 * work stay as they are; what changes is who the client talks to. A second listener is bound to the
 * world that is already there, every packet the client sends is handed to the sandbox's connection
 * instead of the real one, what the sandbox sends is shown to the player unless it speaks of the
 * sandbox's own session, and what the real server sends in the meantime is kept and handed over when
 * the player is back. Leaving undoes what the sandbox changed, sets the player up as the body again and
 * hands over what was kept.
 *
 * <p>Entering does not stop the game. The sandbox's world is loaded on a background thread, the client
 * logs into it while the player goes on playing, and the change of who is in charge falls between two
 * ticks.
 *
 * <p>Derived from Simulatica's {@code WorkshopSession} (MIT, Copyright (c) 2026 Ryan100C), which keeps
 * the connection to the real server alive behind a local one the same way; swapping the client's world,
 * player and game mode is what is left out here.
 */
public final class SandboxSession {
    /** Implemented onto the client's listener base class, to get at the connection a listener belongs to. */
    public interface ConnectionOwner {
        Connection oleland$connection();
    }

    /**
     * How the player stands when the sandbox takes over. The real server keeps the body there, so this
     * is also where the player is put back on leaving.
     */
    public record Stance(int entityId, double x, double y, double z, float yRot, float xRot, float yHeadRot,
                         float yBodyRot, boolean onGround) {
        static Stance of(LocalPlayer player) {
            return new Stance(player.getId(), player.getX(), player.getY(), player.getZ(), player.getYRot(), player.getXRot(),
                    player.getYHeadRot(), player.yBodyRot, player.onGround());
        }

        /** The stance as text; for the self-test. */
        @Override
        public String toString() {
            return "at " + x + " " + y + " " + z + ", looking " + yRot + "° / " + xRot + "°, on the ground=" + onGround;
        }
    }

    /** How far above every id the real server has used the ids of the sandbox's entities start. */
    private static final int ID_MARGIN = 10_000;
    private static volatile SandboxSession current;
    /** Why the last attempt to open a sandbox, or to leave one, failed. */
    private static volatile Throwable lastFailure;
    /** Connections Oleland closed, or whose session is over: what they still have to say counts for nothing. */
    private static final Set<Connection> retiredConnections = Collections.synchronizedSet(
            Collections.newSetFromMap(new WeakHashMap<>()));
    private static final Map<PacketListener, WeakReference<Connection>> listenerOwners =
            Collections.synchronizedMap(new WeakHashMap<>());
    /** The largest id the real server has given an entity while the client listened. */
    private static volatile int highestRealId;
    /** Set while a packet of the sandbox's connection, from before it is in charge, is handled. */
    private static int quietPackets;

    /** The game events of the sandbox that are of its own session: the weather and the world's loading. */
    private static final Set<ClientboundGameEventPacket.Type> SESSION_EVENTS = Set.of(
            ClientboundGameEventPacket.LEVEL_CHUNKS_LOAD_START,
            ClientboundGameEventPacket.START_RAINING,
            ClientboundGameEventPacket.STOP_RAINING,
            ClientboundGameEventPacket.RAIN_LEVEL_CHANGE,
            ClientboundGameEventPacket.THUNDER_LEVEL_CHANGE,
            ClientboundGameEventPacket.LIMITED_CRAFTING,
            ClientboundGameEventPacket.IMMEDIATE_RESPAWN);

    /** The real server's play listener. */
    private final ClientPacketListener real;
    private final Connection realConnection;
    private final int radiusChunks;
    /** The id the player has on the client, which the sandbox's player is given too, see {@code SpawnedPlayerMixin}. */
    private final int playerId;
    /** What the player carried and how they were when the client logged into the sandbox; what its player is started with. */
    private volatile PlayerLoadout loadout;
    private volatile SandboxServer.Pending pending;
    private volatile SandboxServer server;
    private volatile Connection localConnection;
    private volatile ClientPacketListener sandbox;
    private volatile WorldSnapshot snapshot;
    private volatile ClientLevel levelAtSnapshot;
    private volatile GameType sandboxMode;
    private volatile boolean takenOver;
    private volatile boolean active;
    private volatile boolean returning;
    private volatile boolean awaitingFirstTeleport;
    private volatile DisconnectionDetails localFailure;
    private volatile DisconnectionDetails remoteFailure;
    private volatile Screen remoteDisconnectScreen;
    /** What the real server asks for that replaces the world, to be done once the player is back. */
    private volatile Runnable forcedExit;
    /** The real server's request to have the client move to another server: followed once the player is back. */
    private volatile Runnable keptTransfer;
    /** How long the steps of the entry took on the client's thread; for the log. */
    private volatile long launchNanos;
    private volatile long snapshotNanos;
    private volatile long loginNanos;
    /** What the sandbox said before it was in charge, shown in its turn once it is. */
    private final List<Early> early = new ArrayList<>();
    /** How many whole chunks and light updates the sandbox's server sent while it was in charge; for the self-test. */
    private int chunksFromSandbox;
    private int lightsShown;
    private DeferredPackets deferred;
    private WorldUndo undo;
    private PlayerState playerState;
    private volatile Stance body;
    /** Entities that were there when the sandbox took over, and are not the player. */
    private volatile IntSet entitiesBefore;
    private volatile int foreignTouches;
    private volatile long openedNanos;
    private volatile long serverUpNanos;
    private volatile long loggingInNanos;
    private volatile long takenOverNanos;
    private volatile long activeNanos;
    private static volatile long lastExitNanos;

    /** One packet of the sandbox from before it was in charge, and what shows it. */
    private record Early(Packet<?> packet, Runnable show) {
    }

    private SandboxSession(ClientPacketListener real, int radiusChunks, int playerId) {
        this.real = real;
        this.realConnection = real.getConnection();
        this.radiusChunks = radiusChunks;
        this.playerId = playerId;
    }

    public static SandboxSession current() {
        return current;
    }

    public static boolean isActive() {
        return current != null;
    }

    /** The last error that kept a sandbox from opening, or the player from leaving one. */
    public static Throwable lastFailure() {
        return lastFailure;
    }

    public static void fail(Throwable failure) {
        lastFailure = failure;
    }

    static void clearFailure() {
        lastFailure = null;
    }

    // ---------------------------------------------------------------- entering

    /**
     * Starts opening the sandbox around the player. Nothing is held up: the world is loaded in the
     * background, and {@link #tick()} sees to the rest. On failure the real world is as it was,
     * {@link #isActive()} becomes {@code false} in the same or the next tick, and {@link #lastFailure()}
     * says why.
     */
    static void open(int radiusChunks) {
        Minecraft mc = Minecraft.getInstance();
        if (!mc.isSameThread()) {
            throw new IllegalStateException("The sandbox must be opened on the client thread");
        }
        if (current != null) {
            throw new IllegalStateException("A sandbox is already open");
        }
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null || mc.getConnection() == null || mc.hasSingleplayerServer()) {
            throw new IllegalStateException("The sandbox needs a connection to a remote server");
        }
        checkDimensionIsVanilla();

        SandboxSession session = new SandboxSession(mc.getConnection(), radiusChunks, player.getId());
        current = session;
        session.openedNanos = System.nanoTime();
        BlockPos block = player.blockPosition();
        session.pending = SandboxServer.startLoading(new LevelData.RespawnData(
                GlobalPos.of(mc.level.dimension(), block),
                // The world keeps the angle of its spawn point within ±180°. Where the player looks is not.
                Mth.wrapDegrees(player.getYRot()), Mth.clamp(player.getXRot(), -90.0F, 90.0F)));
        OlelandClient.LOGGER.info("Sandbox: asked for at {}, its world is loading in the background", block);
    }

    /** Drives the entry; call once per client tick, see {@link SandboxManager#tick()}. */
    private void advance() {
        if (active) {
            // In charge; the change of who is in charge was made once, see takeOverNow.
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (pending != null) {
            SandboxServer.Pending loading = pending;
            if (!loading.isDone()) {
                return;
            }
            // From here the load is launch's: it leaves nothing behind when it fails.
            pending = null;
            long launchStarted = System.nanoTime();
            SandboxServer started = SandboxServer.launch(loading);
            server = started;
            serverUpNanos = System.nanoTime();
            launchNanos = serverUpNanos - launchStarted;
            OlelandClient.LOGGER.info("Sandbox: the server is starting {} ms after the key", millisSince(openedNanos));
            return;
        }
        SandboxServer started = server;
        if (!started.isInitialized()) {
            if (started.isShutdown()) {
                throw new IllegalStateException("The sandbox server did not start");
            }
            return;
        }
        if (sandbox == null) {
            if (localConnection != null) {
                // Logging in: the sandbox's server has its part to say first, and the play listener
                // comes with it, see rememberListener.
                return;
            }
            LocalPlayer player = mc.player;
            if (!bodyMayStandStill(player)) {
                // The player went up into the air while the sandbox was prepared. The body is left to land.
                return;
            }
            if (mc.getConnection() != real || mc.player == null || mc.level == null) {
                throw new IllegalStateException("The client left the real server while the sandbox was prepared");
            }
            levelAtSnapshot = mc.level;
            long snapshotStarted = System.nanoTime();
            snapshot = WorldSnapshot.capture(mc.level, player.blockPosition(), radiusChunks);
            started.generator().retarget(snapshot);
            snapshotNanos = System.nanoTime() - snapshotStarted;
            login(mc);
            return;
        }
        if (takenOver) {
            takeOverNow(mc);
        }
    }

    /** Logs into the sandbox the way singleplayer logs into its server: over a memory channel. */
    private void login(Minecraft mc) {
        long loginStarted = System.nanoTime();
        // The sandbox's player is started with this, see startThePlayer; it is taken before the server can
        // come to making that player.
        loadout = PlayerLoadout.of(mc.player);
        SandboxServer started = server;
        SocketAddress address = started.getConnection().startMemoryChannel();
        Connection connection = Connection.connectToLocalServer(address);
        localConnection = connection;
        retiredConnections.add(connection);
        connection.initiateServerboundPlayConnection(address.toString(), 0,
                new ClientHandshakePacketListenerImpl(connection, mc, null, null, true, null, message -> {
                }, new LevelLoadTracker(), null));
        connection.send(new ServerboundHelloPacket(mc.getUser().getName(), mc.getUser().getProfileId()));
        loggingInNanos = System.nanoTime();
        loginNanos = loggingInNanos - loginStarted;
        OlelandClient.LOGGER.info("Sandbox: logging in {} ms after the key; {} chunks in the snapshot", millisSince(openedNanos),
                snapshot.chunkCount());
    }

    /** The sandbox's play listener exists and is bound to the world: the change of who is in charge can fall. */
    private void takeOverNow(Minecraft mc) {
        LocalPlayer player = mc.player;
        if (!bodyMayStandStill(player)) {
            // The player jumped in the moment before. The body is left to land, and the sandbox waits.
            return;
        }
        if (mc.level != levelAtSnapshot || mc.getConnection() != real) {
            throw new IllegalStateException("The world changed while the sandbox was prepared");
        }
        long phase = System.nanoTime();

        // The body stays where it is on the real server, so nothing that is in progress may continue.
        if (player.containerMenu != player.inventoryMenu) {
            player.closeContainer();
        }
        mc.gameMode.stopDestroyBlock();
        if (player.isUsingItem()) {
            mc.gameMode.releaseUsingItem(player);
        }
        player.setSprinting(false);
        real.send(new ServerboundPlayerCommandPacket(player, ServerboundPlayerCommandPacket.Action.STOP_SPRINTING));
        real.send(new ServerboundPlayerInputPacket(Input.EMPTY));
        LocalPlayerInputAccessor input = (LocalPlayerInputAccessor) player;
        input.oleland$lastInput(Input.EMPTY);
        input.oleland$wasSprinting(false);
        if (!player.isPassenger()) {
            // What the client sends when nothing moves. It has the server look at where the body is now
            // and find it standing on something, instead of going by the body's last movement.
            real.send(new ServerboundMovePlayerPacket.StatusOnly(player.onGround(), player.horizontalCollision));
        }
        long held = System.nanoTime();

        body = Stance.of(player);
        playerState = PlayerState.capture(mc);
        undo = new WorldUndo(mc.level, real);
        deferred = new DeferredPackets();
        entitiesBefore = new IntOpenHashSet();
        int highest = Math.max(highestRealId, player.getId());
        for (Entity entity : mc.level.entitiesForRendering()) {
            entitiesBefore.add(entity.getId());
            highest = Math.max(highest, entity.getId());
        }
        entitiesBefore.remove(player.getId());
        // One counter for client and sandbox server alike, since they share the game's classes: from here
        // their entities cannot be mistaken for the real server's.
        int floor = highest + ID_MARGIN;
        EntityAccessor.oleland$entityCounter().updateAndGet(value -> Math.max(value, floor));

        active = true;
        awaitingFirstTeleport = true;
        if (player.isPassenger()) {            // The sandbox has nothing to ride in; the real server keeps the body where it sits.
            player.stopRiding();
        }
        mc.gameMode.setLocalMode(sandboxMode);
        // Fabric API's events for mods are told that the sandbox's connection has come to the game.
        FabricNetworking.joined(sandbox);
        // What the sandbox had said before it was the one in charge, in its turn.
        List<Early> waiting = List.copyOf(early);
        early.clear();
        for (Early packet : waiting) {
            show(packet.packet(), packet.show());
        }
        localConnection.send(new ServerboundPlayerLoadedPacket());
        catchUpInventory(player);
        // The sandbox's server put its player where its world's spawn point is. It is told where the body
        // stands now; the client goes on from there in the same tick.
        SandboxServer started = server;
        started.execute(() -> placeThePlayer(started));
        activeNanos = System.nanoTime();
        OlelandClient.LOGGER.info("Sandbox: in charge {} ms after the key; the body is left {} ({} ms), the change itself {} ms, "
                        + "{} packets of the sandbox kept for it; starting the server {} ms, the snapshot {} ms, logging in {} ms",
                millisSince(openedNanos), body, millisBetween(phase, held), millisBetween(held, activeNanos), waiting.size(),
                launchNanos / 1_000_000L, snapshotNanos / 1_000_000L, loginNanos / 1_000_000L);
    }

    /**
     * The sandbox's login packet arrived. Called from the client thread by the play listener's mixin,
     * before vanilla acts on the packet, which it then leaves to this session.
     */
    public void loginArrived(ClientboundLoginPacket packet) {
        sandboxMode = packet.commonPlayerSpawnInfo().gameType();
        takenOver = true;
        takenOverNanos = System.nanoTime();
        OlelandClient.LOGGER.info("Sandbox: logged in {} ms after the key", (takenOverNanos - openedNanos) / 1_000_000L);
    }

    /** Whether the connection is the one to the sandbox of this session. */
    public boolean ownsLocal(Connection connection) {
        return connection == localConnection;
    }

    public boolean isReturning() {
        return returning;
    }

    /** Whether the sandbox is in charge, that is the client talks to it and not to the real server. */
    public boolean inCharge() {
        return active && !returning;
    }

    // ---------------------------------------------------------------- sandbox to client

    /** A packet of the sandbox's server. {@code show} hands it to the client as vanilla would. */
    private void fromSandbox(Packet<?> packet, Runnable show) {
        if (returning) {
            // Nothing of the sandbox is shown once leaving has begun.
            return;
        }
        if (!active) {
            if (packet instanceof ClientboundKeepAlivePacket || packet instanceof ClientboundPingPacket
                    || packet instanceof ClientboundLoginPacket) {
                // Of the login packet only what the sandbox's server wants of its player is kept, see the
                // listener's mixin; nothing else of it comes to the player.
                show.run();
                return;
            }
            early.add(new Early(packet, show));
            return;
        }
        show(packet, show);
    }

    private void show(Packet<?> packet, Runnable show) {
        if (packet instanceof ClientboundKeepAlivePacket || packet instanceof ClientboundPingPacket) {
            show.run();
            return;
        }
        if (packet instanceof ClientboundPlayerPositionPacket position && awaitingFirstTeleport) {
            // Where the sandbox's server put the player: exactly where they stand. Only its question is
            // answered; setting them there again would cost them their speed.
            awaitingFirstTeleport = false;
            localConnection.send(new ServerboundAcceptTeleportationPacket(position.id()));
            return;
        }
        if (packet instanceof ClientboundRespawnPacket || packet instanceof ClientboundStartConfigurationPacket) {
            // The sandbox's server replaces its world or its data, as {@code /reload} does. It is left.
            OlelandClient.LOGGER.info("Sandbox: its server starts over ({}) and is left", packet.getClass().getSimpleName());
            localFailure = new DisconnectionDetails(Component.literal("The sandbox started over"));
            SandboxManager.requestReturn();
            return;
        }
        if (packet instanceof ClientboundGameEventPacket event && SESSION_EVENTS.contains(event.getEvent())) {
            return;
        }
        // What changes a chunk without setting a block, its block entities' data or its light, takes the
        // chunk down first, as it is now. Blocks are heard of before they change, see blockAboutToChange.
        if (packet instanceof ClientboundBlockEntityDataPacket blockEntity) {
            undo.chunkAboutToChange(blockEntity.getPos().getX() >> 4, blockEntity.getPos().getZ() >> 4);
        } else if (packet instanceof ClientboundLightUpdatePacket light) {
            if (!undo.changedAround(light.getX(), light.getZ())) {
                // The light of a chunk where nothing changed: what the sandbox's server worked out on
                // loading the chunk. The client has the real server's for the same blocks, and outside
                // the snapshot the sandbox has nothing but void, whose light is not the world's.
                return;
            }
            lightsShown++;
            undo.chunkAboutToChange(light.getX(), light.getZ());
        }
        if (packet instanceof ClientboundLevelChunkWithLightPacket) {
            chunksFromSandbox++;
        }
        PacketRoutes.Handling handling = PacketRoutes.of(packet.getClass());
        if (handling == PacketRoutes.Handling.DROP || handling == null) {
            if (handling == null) {
                OlelandClient.LOGGER.warn("Sandbox: no route for a packet of the sandbox: {}", packet.getClass().getName());
            }
            return;
        }
        if (packet instanceof ClientboundAddEntityPacket added) {
            undo.entityAdded(added.getId(), added.getType());
        } else if (touchesEntity(packet)) {
            foreignTouches++;
        }
        show.run();
    }

    /** Whether the packet speaks of an entity that was there before the sandbox; if so it is counted. */
    private boolean touchesEntity(Packet<?> packet) {
        int id = entityIdOf(packet);
        if (id < 0 || id == body.entityId() || !entitiesBefore.contains(id)) {
            return false;
        }
        OlelandClient.LOGGER.warn("Sandbox: {} speaks of the real server's entity {}", packet.getClass().getSimpleName(), id);
        return true;
    }

    private static int entityIdOf(Packet<?> packet) {
        if (packet instanceof ClientboundSetEntityDataPacket data) {
            return data.id();
        }
        if (packet instanceof ClientboundSetEquipmentPacket equipment) {
            return equipment.getEntity();
        }
        if (packet instanceof ClientboundTeleportEntityPacket teleport) {
            return teleport.id();
        }
        if (packet instanceof ClientboundEntityPositionSyncPacket sync) {
            return sync.id();
        }
        if (packet instanceof ClientboundRotateHeadPacket head) {
            return ((RotateHeadPacketAccessor) head).oleland$entityId();
        }
        if (packet instanceof ClientboundUpdateAttributesPacket attributes) {
            return attributes.getEntityId();
        }
        if (packet instanceof ClientboundUpdateMobEffectPacket effect) {
            return effect.getEntityId();
        }
        if (packet instanceof ClientboundSetPassengersPacket passengers) {
            return passengers.getVehicle();
        }
        if (packet instanceof ClientboundSetEntityLinkPacket link) {
            return link.getSourceId();
        }
        return -1;
    }

    // ---------------------------------------------------------------- real server to client

    /** A packet of the real server. {@code show} hands it to the client as vanilla would. */
    private void fromReal(Packet<?> packet, Runnable show) {
        if (!inCharge()) {
            noteId(packet);
            show.run();
            return;
        }
        if (packet instanceof ClientboundKeepAlivePacket || packet instanceof ClientboundPingPacket) {
            // The real server would kick the player without an answer, and asks every few seconds.
            show.run();
            return;
        }
        if (packet instanceof ClientboundRespawnPacket || packet instanceof ClientboundStartConfigurationPacket
                || packet instanceof ClientboundLoginPacket) {
            // The real server replaces the world, or its data. That is for once the player is back.
            if (forcedExit == null) {
                OlelandClient.LOGGER.info("Real server: {} while the sandbox is in charge; it is left first",
                        packet.getClass().getSimpleName());
                forcedExit = show;
                SandboxManager.requestReturn();
            }
            return;
        }
        if (RemoteTransient.is(packet)) {
            return;
        }
        if (packet instanceof ClientboundTransferPacket) {
            // Following the transfer now would do away with the connection the world belongs to. The
            // sandbox goes on; it is followed once the player is back, after everything else the server
            // sent is handed over, see returnToRemote.
            notifyLocal(Component.translatable("oleland.message.transfer_deferred"));
            if (keptTransfer == null) {
                keptTransfer = show;
            }
            return;
        }
        if (packet instanceof ClientboundRemoveEntitiesPacket removed) {
            DeferredPackets.forgetEntities(deferred, removed);
        } else if (packet instanceof ClientboundForgetLevelChunkPacket forgotten) {
            DeferredPackets.forgetChunk(deferred, forgotten);
        }
        deferred.keep(packet);
    }

    private static void noteId(Packet<?> packet) {
        if (packet instanceof ClientboundAddEntityPacket added) {
            highestRealId = Math.max(highestRealId, added.getId());
        }
    }

    // ---------------------------------------------------------------- the one place packets are handed out

    /**
     * Hands {@code packet} of {@code listener} to the client: as vanilla would when no sandbox is in
     * charge, and as this session says otherwise. Every packet the client receives comes through here,
     * the members of a bundle included.
     */
    public static void dispatch(PacketListener listener, Packet<?> packet, Runnable show) {
        SandboxSession session = current;
        Connection owner = ownerOf(listener);
        if (session != null && owner == session.localConnection) {
            if (listener == session.sandbox) {
                session.fromSandbox(packet, show);
                return;
            }
            // Still logging in or configuring: vanilla, only that nothing it shows may reach the screen.
            quietPackets++;
            try {
                show.run();
            } finally {
                quietPackets--;
            }
            return;
        }
        if (session != null && listener == session.real) {
            session.fromReal(packet, show);
            return;
        }
        if (owner != null && retiredConnections.contains(owner)) {
            return;
        }
        noteId(packet);
        show.run();
    }

    /**
     * A block of {@code level} is about to be set to {@code state}. Called for every block that changes
     * anywhere in the game, from the thread that changes it.
     *
     * <p>The world on the screen is the real one, so a change the sandbox makes to it is a change to that
     * world, and the chunk is taken down as it is now, before anything of it is different, to be put back
     * whole when the player leaves. It is heard of here and not when a packet of the sandbox arrives,
     * because the first change to a chunk is often the client's own doing, predicted before the sandbox's
     * server knows of it.
     */
    public static void blockAboutToChange(Level level, BlockPos pos, BlockState state) {
        SandboxSession session = current;
        if (session == null || session.levelAtSnapshot != level) {
            // Not the world on the screen: none is open, or it is the sandbox's own world.
            return;
        }
        if (!session.active || session.returning || session.undo == null || level.getBlockState(pos) == state) {
            return;
        }
        session.undo.chunkAboutToChange(pos.getX() >> 4, pos.getZ() >> 4);
    }

    /** Whether a screen the sandbox's logging in wants to show is to be left out. */
    public static boolean keepScreensOff() {
        return quietPackets > 0;
    }

    /** Whether this is a connection whose session is over, or that Oleland closed: what it still has to say counts for nothing. */
    public static boolean retired(Connection connection) {
        return retiredConnections.contains(connection);
    }

    /** The connection a listener belongs to, or {@code null}. */
    public static Connection ownerOf(PacketListener listener) {
        WeakReference<Connection> reference = listenerOwners.get(listener);
        return reference == null ? null : reference.get();
    }

    public static void rememberListener(Connection connection, PacketListener listener) {
        listenerOwners.put(listener, new WeakReference<>(connection));
        SandboxSession session = current;
        if (session != null && connection == session.localConnection && listener instanceof ClientPacketListener play) {
            // The sandbox's play listener is bound to the world that is on the screen. Left alone, vanilla
            // would have it make a world of its own from the packets of the sandbox's server.
            ((ClientPacketListenerAccessor) play).oleland$level(Minecraft.getInstance().level);
            session.sandbox = play;
        }
    }

    // ---------------------------------------------------------------- client to the servers

    /**
     * Whether a packet on its way out on the real connection is to go to the sandbox instead, which is
     * so for everything the sandbox is in charge, except what only answers the protocol: the real server
     * would kick the player without it, and it asks for that on its own.
     */
    public static boolean toTheSandbox(Connection connection, Packet<?> packet) {
        SandboxSession session = current;
        if (session == null || !session.inCharge() || session.realConnection != connection) {
            return false;
        }
        if (answersTheProtocol(packet)) {
            return false;
        }
        Connection local = session.localConnection;
        if (local == null) {
            // In charge without a way to the sandbox: the packet is dropped here, for the one thing it
            // must not do is reach the real server in the player's name.
            return true;
        }
        local.send(packet);
        return true;
    }

    /**
     * A packet that only answers what the real server asked for on its own and carries nothing of what the
     * player did: the keep-alive, a ping, and the end of a client tick.
     */
    private static boolean answersTheProtocol(Packet<?> packet) {
        return packet instanceof ServerboundKeepAlivePacket || packet instanceof ServerboundPongPacket
                || packet instanceof ServerboundClientTickEndPacket;
    }

    // ---------------------------------------------------------------- chat

    /**
     * Whether a chat message typed in the sandbox goes to the sandbox: sent unsigned, for the real
     * server's chain of signatures is not spent on the sandbox's chat.
     */
    public static boolean chatToTheSandbox(ClientPacketListener listener, String message) {
        SandboxSession session = inChargeFor(listener);
        if (session == null) {
            return false;
        }
        session.localConnection.send(new ServerboundChatPacket(message, Instant.now(), 0L, null,
                new LastSeenMessages.Update(0, new BitSet(), LastSeenMessages.Update.IGNORE_CHECKSUM)));
        return true;
    }

    /** The same for a command: sent as vanilla sends one without arguments to sign. */
    public static boolean commandToTheSandbox(ClientPacketListener listener, String command) {
        SandboxSession session = inChargeFor(listener);
        if (session == null) {
            return false;
        }
        session.localConnection.send(new ServerboundChatCommandPacket(command));
        return true;
    }

    private static SandboxSession inChargeFor(ClientPacketListener listener) {
        SandboxSession session = current;
        return session != null && session.inCharge() && listener == session.real && session.localConnection != null ? session : null;
    }

    // ---------------------------------------------------------------- the sandbox server's side

    /**
     * Starts the player the sandbox's server has just made for the client the way the client's player is:
     * under their id, with what they carry, as healthy, fed and experienced. Called on the server's
     * thread, before anything on the server knows the player.
     */
    public static void startThePlayer(MinecraftServer server, ServerPlayer player) {
        SandboxSession session = current;
        if (session == null || session.server != server) {
            return;
        }
        player.setId(session.playerId);
        PlayerLoadout taken = session.loadout;
        if (taken != null) {
            taken.applyTo(player);
        }
    }

    /**
     * What changed in the inventory since the loadout was taken, in the moment the client logged in, is
     * given to the sandbox's player now, as the creative inventory gives it. The sandbox's server told
     * the client what it started its player with, which was what the client had then.
     */
    private void catchUpInventory(LocalPlayer player) {
        PlayerLoadout taken = loadout;
        Connection local = localConnection;
        if (taken == null || local == null) {
            return;
        }
        for (int slot = 0; slot < taken.items().size(); slot++) {
            ItemStack stack = player.getInventory().getItem(slot);
            if (!taken.sameItem(slot, stack)) {
                local.send(new ServerboundSetCreativeModeSlotPacket(PlayerLoadout.menuSlot(slot), stack.copy()));
            }
        }
        int selected = player.getInventory().getSelectedSlot();
        if (selected != taken.selectedSlot()) {
            local.send(new ServerboundSetCarriedItemPacket(selected));
        }
    }

    /**
     * On the sandbox server's thread: its player is put where the body stands, as the client has them.
     * Vanilla put them where the world's spawn point is, a block's centre, looking the spawn point's
     * way; the real server has the body exactly where the client last had them, and the two are to
     * agree from the first tick on.
     */
    private void placeThePlayer(SandboxServer started) {
        List<ServerPlayer> players = started.getPlayerList().getPlayers();
        Stance stance = body;
        if (players.size() != 1 || stance == null) {
            OlelandClient.LOGGER.warn("Sandbox: the server has {} player(s), so the body's stance could not be given to it",
                    players.size());
            return;
        }
        ServerPlayer player = players.get(0);
        player.teleportSetPosition(new PositionMoveRotation(new Vec3(stance.x(), stance.y(), stance.z()), Vec3.ZERO,
                stance.yRot(), stance.xRot()), Set.of());
        player.setYHeadRot(stance.yHeadRot());
        player.setYBodyRot(stance.yBodyRot());
        player.setOnGround(stance.onGround());
        // From here the server takes the client's word for where the player is, as after a teleport.
        player.connection.resetPosition();
    }

    // ---------------------------------------------------------------- leaving

    /** Gives the sandbox up before it ever was in charge: nothing of the client has to be undone. */
    private void abandon() {
        returning = true;
        SandboxServer started = server;
        server = null;
        SandboxServer.Pending loading = pending;
        pending = null;
        Connection local = localConnection;
        localConnection = null;
        if (local != null) {
            local.disconnect(Component.literal("Leaving the sandbox"));
        }
        long now = System.nanoTime();
        if (started != null) {
            stopping.add(new Stopping(started, now));
            started.stopTicking();
        } else if (loading != null) {
            abandoning.add(loading);
        }
        FabricNetworking.restore(real);
        current = null;
    }

    /**
     * Leaves the sandbox. What the sandbox changed is undone and the player is the body again, both
     * between two ticks; what the real server sent in the meantime is handed over; the sandbox's server
     * stops in the background and its world is removed once it has, see {@link #finishStopping()}.
     */
    public void returnToRemote() {
        Minecraft mc = Minecraft.getInstance();
        if (!mc.isSameThread()) {
            mc.execute(this::returnToRemote);
            return;
        }
        if (returning) {
            return;
        }
        if (!mc.isRunning()) {
            // Closing the window must not wait for anything.
            shutdown();
            return;
        }
        if (!active) {
            abandon();
            return;
        }
        long exitStarted = System.nanoTime();
        returning = true;
        boolean clean = true;
        long restored = exitStarted;
        try {
            clean &= attempt(() -> {
                LocalPlayer player = mc.player;
                // A container the sandbox opened is closed on the client only: the real server has none to close.
                if (player.containerMenu != player.inventoryMenu) {
                    player.clientSideCloseContainer();
                }
                if (mc.screen != null) {
                    mc.setScreen(null);
                }
                mc.gameMode.stopDestroyBlock();
                undo.restore();
                playerState.restore(mc);
                // The body: where it stood and where it looked when the sandbox took over. The way of
                // looking is set apart from the place: vanilla's absSnapTo with it takes the angle modulo
                // 360°, and a player who has turned three times looks at 400°.
                player.absSnapTo(body.x(), body.y(), body.z());
                player.setYRot(body.yRot());
                player.yRotO = body.yRot();
                player.setXRot(body.xRot());
                player.xRotO = body.xRot();
                player.setYHeadRot(body.yHeadRot());
                player.yHeadRotO = body.yHeadRot();
                player.setYBodyRot(body.yBodyRot());
                player.yBodyRotO = body.yBodyRot();
                player.setOnGround(body.onGround());
                player.setDeltaMovement(Vec3.ZERO);
            }, "put the player and the world back");
            restored = System.nanoTime();
            // From here on what the client sends goes to the real server again.
            active = false;
        } finally {
            SandboxServer started = server;
            server = null;
            Connection local = localConnection;
            localConnection = null;
            stopping.add(new Stopping(started, exitStarted));
            started.stopTicking();
            local.disconnect(Component.literal("Leaving the sandbox"));
            FabricNetworking.restore(real);
        }
        int handedOver = deferred.size();
        clean &= attempt(() -> deferred.replay(packet -> ((Packet<ClientGamePacketListener>) packet).handle(real)), "hand over what the real server sent in the meantime");
        deferred.clear();
        // Outside the tick in which the sandbox was left, and after everything else the server sent:
        // both do away with the world or the connection it belongs to.
        Runnable after = forcedExit != null ? forcedExit : keptTransfer;
        forcedExit = null;
        keptTransfer = null;
        undo.reportIfIncomplete();
        current = null;
        lastExitNanos = System.nanoTime() - exitStarted;
        OlelandClient.LOGGER.info("Sandbox left in {} ms in all: the player and the world back after {} ({}), {} packets of the real server handed over"
                        + " ({} came in while the sandbox was in charge)", lastExitNanos / 1_000_000L, millisBetween(exitStarted, restored), undo,
                handedOver, deferred.received());
        if (!realConnection.isConnected()) {
            // The real server is gone; show why, as vanilla would after a disconnect.
            mc.disconnect(remoteDisconnectScreen, false, false);
        } else if (localFailure != null) {
            notifyLocal(Component.translatable("oleland.message.local_connection_lost", localFailure.reason()));
        }
        if (!clean) {
            // The world is back, but the server's data may not be as the server knows it. Joining again puts it right.
            notifyLocal(Component.translatable("oleland.message.server_data_not_restored"));
        }
        if (after != null) {
            // Outside the tick in which the sandbox was left.
            mc.execute(after);
        }
    }

    // ---------------------------------------------------------------- once per tick

    /** Drives the open sandbox, if any, and sees to the servers of sandboxes that stop in the background. */
    public static void tick() {
        SandboxSession session = current;
        if (session != null && !session.returning) {
            session.advance();
        }
        finishStopping();
    }

    /** A sandbox whose server stops, or is to stop, in the background. */
    private static final class Stopping {
        final SandboxServer server;
        /** When leaving was asked for. */
        final long leftNanos;
        /** Whether the player was told that this server takes long. */
        boolean warned;

        Stopping(SandboxServer server, long leftNanos) {
            this.server = server;
            this.leftNanos = leftNanos;
        }
    }

    /** The servers of sandboxes that were left, in the order of leaving. Used on the client thread only. */
    private static final Deque<Stopping> stopping = new ArrayDeque<>();
    /** Worlds still loading for sandboxes that were given up. Used on the client thread only. */
    private static final Deque<SandboxServer.Pending> abandoning = new ArrayDeque<>();
    /** How long a server that was told to stop may take to have its thread ended before it is said. */
    private static final long STOPPING_WARN_NANOS = 10_000_000_000L;

    /** Says and removes what is left of the sandboxes whose servers have ended by now. */
    private static void finishStopping() {
        Iterator<SandboxServer.Pending> loads = abandoning.iterator();
        while (loads.hasNext()) {
            SandboxServer.Pending loading = loads.next();
            if (loading.isDone()) {
                attempt(() -> SandboxServer.discard(loading), "remove the world of a sandbox that was given up");
                loads.remove();
            }
        }
        Iterator<Stopping> left = stopping.iterator();
        while (left.hasNext()) {
            Stopping stoppingServer = left.next();
            long since = System.nanoTime() - stoppingServer.leftNanos;
            if (stoppingServer.server.isShutdown()) {
                // The directory exists only as long as the server does.
                attempt(() -> SandboxServer.deleteDirectory(stoppingServer.server.directory()), "remove the sandbox world");
                OlelandClient.LOGGER.info("Sandbox: the server stopped {} ms after leaving was asked for", since / 1_000_000L);
                left.remove();
            } else if (!stoppingServer.warned && since > STOPPING_WARN_NANOS) {
                stoppingServer.warned = true;
                OlelandClient.LOGGER.warn("The sandbox's server has not stopped {} s after the player left it", since / 1_000_000_000L);
            }
        }
    }

    // ---------------------------------------------------------------- connections that close

    /**
     * The connection to the sandbox closed on its own, for example because its server crashed. Going
     * back to the real world is the only thing left to do; the reason is told there.
     */
    public static void localConnectionFailed(Connection connection) {
        SandboxSession session = current;
        if (session == null || session.returning || session.localConnection != connection
                || connection.isConnected() || connection.isConnecting()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            if (current != session || session.returning) {
                return;
            }
            DisconnectionDetails details = connection.getDisconnectionDetails();
            session.noteLocalFailure(details != null ? details : new DisconnectionDetails(Component.literal("closed")));
            SandboxManager.requestReturn();
        });
    }

    /**
     * The sandbox dropped its player, or could not be entered. They go back to the real world, where
     * the reason is told.
     *
     * @param details why; {@code null} to ask the connection to the sandbox
     */
    public void sandboxDisconnected(DisconnectionDetails details) {
        if (returning) {
            return;
        }
        Connection local = localConnection;
        if (details == null && local != null) {
            details = local.getDisconnectionDetails();
        }
        if (details != null) {
            noteLocalFailure(details);
        }
        SandboxManager.requestReturn();
    }

    private void noteLocalFailure(DisconnectionDetails details) {
        localFailure = details;
    }

    /** The real server disconnected while the sandbox was in charge; its screen is kept for when the player is back. */
    public void remoteDisconnected(DisconnectionDetails details, Screen screen) {
        remoteFailure = details;
        remoteDisconnectScreen = screen;
    }

    /** The game is closing: stop the sandbox without showing anything. */
    public static void shutdown() {
        for (Stopping left : stopping) {
            // Nobody is left to see to them afterwards.
            attempt(() -> {
                left.server.halt(true);
                if (left.server.isShutdown()) {
                    SandboxServer.deleteDirectory(left.server.directory());
                }
            }, "remove a sandbox world while the game closes");
        }
        stopping.clear();
        SandboxSession session = current;
        if (session == null) {
            return;
        }
        session.returning = true;
        SandboxServer server = session.server;
        Connection local = session.localConnection;
        boolean clean = attempt(() -> {
            if (local != null) {
                local.disconnect(Component.literal("Client closing"));
            }
            if (server != null) {
                server.halt(true);
            }
        }, "stop the sandbox while the game closes");
        if (server != null && server.isShutdown()) {
            clean &= attempt(() -> SandboxServer.deleteDirectory(server.directory()), "remove the sandbox world while the game closes");
        }
        current = null;
        if (!clean || !abandoning.isEmpty() || session.pending != null) {
            OlelandClient.LOGGER.error("The sandbox was not closed cleanly; a world may be left in {}", SandboxServer.root());
        }
    }

    // ---------------------------------------------------------------- for the self-test and the log

    /** When this sandbox was asked for. */
    public long openedNanos() {
        return openedNanos;
    }

    /** How long after the key the sandbox's server was started, in milliseconds, or {@code -1} until then. */
    public long serverUpAfterMillis() {
        return serverUpNanos == 0 ? -1L : (serverUpNanos - openedNanos) / 1_000_000L;
    }

    /** How long after the key the sandbox was in charge, in milliseconds, or {@code -1} until then. */
    public long inChargeAfterMillis() {
        return activeNanos == 0 ? -1L : (activeNanos - openedNanos) / 1_000_000L;
    }

    /** How long the last leaving took, in milliseconds: from being asked for to the player being back with everything handed over. */
    public static long lastExitMillis() {
        return lastExitNanos / 1_000_000L;
    }

    /** How long leaving this sandbox took when it was asked for; for {@link SandboxManager}. */
    public boolean wasInCharge() {
        return activeNanos != 0;
    }

    public SandboxServer server() {
        return server;
    }

    /** The snapshot the sandbox was made from, or {@code null} until it was taken. */
    public WorldSnapshot snapshot() {
        return snapshot;
    }

    /** Where the body was left when the sandbox took over; {@code null} until then. */
    public Stance body() {
        return body;
    }

    /** The sandbox's listener, bound to the real world. */
    public ClientPacketListener sandboxListener() {
        return sandbox;
    }

    /** The real server's listener, which is still the client's. */
    public ClientPacketListener realListener() {
        return real;
    }

    public int deferredCount() {
        return deferred == null ? 0 : deferred.size();
    }

    public int deferredReceived() {
        return deferred == null ? 0 : deferred.received();
    }

    public int deferredBlockUpdatesAt(BlockPos pos) {
        return deferred == null ? 0 : deferred.blockUpdatesAt(pos);
    }

    public int changedChunks() {
        return undo == null ? 0 : undo.changedChunks();
    }

    public int addedEntities() {
        return undo == null ? 0 : undo.addedEntities();
    }

    public int missingChunks() {
        return undo == null ? 0 : undo.missingChunks();
    }

    /** How many whole chunks the sandbox's server sent; the client has the real server's and shows none of them. */
    public int chunksFromSandbox() {
        return chunksFromSandbox;
    }

    /** How many of the sandbox's light updates were shown to the client. */
    public int lightsShown() {
        return lightsShown;
    }

    /** How many of the sandbox's packets spoke of an entity that was there before it; {@code 0} unless something is wrong. */
    public int foreignTouches() {
        return foreignTouches;
    }

    /** Tells the player something, wherever they are. */
    public static void notifyLocal(Component message) {
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            if (mc.player != null) {
                mc.player.displayClientMessage(message, false);
            } else {
                OlelandClient.LOGGER.info("{}", message.getString());
            }
        });
    }

    /**
     * Whether the sandbox has seen {@code connection} to the real server close and keeps its screen for
     * when the player is back. Vanilla has the game mode finish such a disconnect on every tick until it
     * is done, and while the sandbox is in charge it is not: the disconnect was seen the first time, and
     * the sandbox goes on.
     */
    public static boolean keepsTheRealServersDisconnect(Connection connection) {
        SandboxSession session = current;
        return session != null && session.inCharge() && session.remoteFailure != null && session.realConnection == connection;
    }

    /** The real server disconnected while the sandbox was in charge: said in the sandbox, where the player may stay. */
    public static void notifyRemoteDisconnected(DisconnectionDetails details) {
        notifyLocal(Component.translatable("oleland.message.remote_disconnected", details.reason()));
    }

    private static boolean attempt(Runnable action, String what) {
        try {
            action.run();
            return true;
        } catch (RuntimeException | Error failure) {
            OlelandClient.LOGGER.error("Could not {}", what, failure);
            return false;
        }
    }

    private static long millisSince(long fromNanos) {
        return (System.nanoTime() - fromNanos) / 1_000_000L;
    }

    private static long millisBetween(long fromNanos, long toNanos) {
        return (toNanos - fromNanos) / 1_000_000L;
    }

    /**
     * The snapshot fits the section layout of the vanilla dimension types. A server that uses a dimension
     * type of its own may have another layout, which would place the blocks at the wrong heights.
     */
    private static void checkDimensionIsVanilla() {
        Minecraft mc = Minecraft.getInstance();
        ResourceKey<Level> dimension = mc.level.dimension();
        ResourceKey<DimensionType> expected = dimension.equals(Level.NETHER) ? BuiltinDimensionTypes.NETHER
                : dimension.equals(Level.END) ? BuiltinDimensionTypes.END : BuiltinDimensionTypes.OVERWORLD;
        var ops = mc.level.registryAccess().createSerializationContext(JsonOps.INSTANCE);
        Holder<DimensionType> builtin = mc.level.registryAccess().lookupOrThrow(Registries.DIMENSION_TYPE).getOrThrow(expected);
        if (!Objects.equals(DimensionType.NETWORK_CODEC.encodeStart(ops, builtin.value()).getOrThrow(),
                DimensionType.NETWORK_CODEC.encodeStart(ops, mc.level.dimensionType()).getOrThrow())) {
            throw new UnsupportedOperationException("The sandbox supports the vanilla dimension types only");
        }
    }

    /**
     * Whether the real server lets the body be where it is without hearing from it. Vanilla marks a player
     * as flying who neither falls nor has anything but air around and under them, and kicks them once that
     * has lasted four seconds. The mark is made on every movement the client reports and kept while none
     * comes, so a body left in mid-air is kicked for doing no more than stand still. The body is left only
     * from a place the server takes as standing, or in one of the states vanilla exempts.
     *
     * <p>The server puts up with a body hanging up to half a block over something. This does not: while the
     * body is still on its way down, it is left to land first.
     */
    static boolean bodyMayStandStill(LocalPlayer player) {
        if (player.isSpectator() || player.getAbilities().mayfly || player.hasEffect(MobEffects.LEVITATION)
                || player.isFallFlying() || player.isAutoSpinAttack() || player.isPassenger() || player.isSleeping()) {
            return true;
        }
        if (nothingButAirAround(player)) {
            return false;
        }
        return player.onGround() || player.isInWater() || player.isInLava() || player.onClimbable()
                || player.getDeltaMovement().y >= -0.03125;
    }

    /**
     * The server's own test, {@code ServerGamePacketListenerImpl.noBlocksAround} of 1.21.11: nothing but
     * air around the body and for a little more than half a block under it.
     */
    private static boolean nothingButAirAround(Entity entity) {
        return entity.level().getBlockStates(entity.getBoundingBox().inflate(0.0625).expandTowards(0.0, -0.55, 0.0))
                .allMatch(BlockState::isAir);
    }
}
