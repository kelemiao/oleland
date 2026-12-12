package io.github.kelemiao.oleland.sandbox;

import com.mojang.serialization.JsonOps;
import io.github.kelemiao.oleland.OlelandClient;
import io.github.kelemiao.oleland.mixin.session.ClientLevelAccessor;
import io.github.kelemiao.oleland.mixin.session.LocalPlayerInputAccessor;
import io.github.kelemiao.oleland.mixin.session.MinecraftAccessor;
import io.github.kelemiao.oleland.snapshot.WorldSnapshot;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.LevelLoadingScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl;
import net.minecraft.client.multiplayer.ClientHandshakePacketListenerImpl;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.LevelLoadTracker;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.Connection;
import net.minecraft.network.DisconnectionDetails;
import net.minecraft.network.PacketListener;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundTransferPacket;
import net.minecraft.network.protocol.common.ServerboundKeepAlivePacket;
import net.minecraft.network.protocol.common.ServerboundPongPacket;
import net.minecraft.network.protocol.game.ServerboundClientTickEndPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerInputPacket;
import net.minecraft.network.protocol.login.ServerboundHelloPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.dimension.BuiltinDimensionTypes;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.storage.LevelData;
import net.minecraft.world.phys.Vec3;

import java.lang.ref.WeakReference;
import java.net.SocketAddress;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

/**
 * One open sandbox: a local server in the foreground and the real session in the background.
 *
 * <p>Derived from Simulatica's {@code WorkshopSession} (MIT, Copyright (c) 2026 Ryan100C). Left out here
 * are the parts about server resource packs, whose requests are kept until the player is back instead,
 * and the Litematica parts.
 */
public final class SandboxSession {
    /** Implemented onto the client's listener base class, to get at the connection a listener belongs to. */
    public interface ConnectionOwner {
        Connection oleland$connection();
    }

    private static final List<ResourceKey<Level>> VANILLA_DIMENSIONS = List.of(Level.OVERWORLD, Level.NETHER, Level.END);
    /** How long to wait for the sandbox server, or for the real world, to become ready. */
    private static final long WAIT_TIMEOUT_NANOS = 120_000_000_000L;

    private static volatile SandboxSession current;
    /** Set while an action runs with the client's fields pointing at the real session, see RemoteSession.run. */
    private static final ThreadLocal<RemoteSession> scope = new ThreadLocal<>();
    /** The connections whose packets the current thread is working on, innermost last. Any thread. */
    private static final ThreadLocal<Deque<Connection>> packetScope = ThreadLocal.withInitial(ArrayDeque::new);
    /** Connections whose late callbacks must be ignored, such as a sandbox connection after it was closed. */
    private static final Set<Connection> retiredConnections = Collections.synchronizedSet(
            Collections.newSetFromMap(new WeakHashMap<>()));
    private static final Map<PacketListener, WeakReference<Connection>> listenerOwners =
            Collections.synchronizedMap(new WeakHashMap<>());
    /** Why the last attempt to open a sandbox, or to return from one, failed. */
    private static volatile Throwable lastFailure;
    /** Packets that were on their way to the real server from the sandbox's side, see leaksToRealServer. */
    private static final AtomicInteger outboundLeaks = new AtomicInteger();
    /** The first of them since the last sandbox was opened, for the log and the self-test. */
    private static volatile String firstOutboundLeak;

    private final RemoteSession remote;
    private final WorldSnapshot snapshot;
    private volatile SandboxServer server;
    private volatile Connection localConnection;
    private volatile boolean returning;
    private volatile DisconnectionDetails localFailure;
    /** Set while the client shows the sandbox, or nothing at all, in between the real world leaving the screen and coming back. */
    private volatile boolean sandboxShown;
    /** What the player saw when the picture was kept, and has to go on seeing in the sandbox, see {@link ViewPose}. */
    private volatile ViewPose view;
    /** Set once the sandbox's server has said where its player is. */
    private volatile boolean placed;
    /**
     * Set once the sandbox has taken the place of the picture of the real world. Until then that picture
     * is kept on the screen, see {@link FrameHold}.
     */
    private volatile boolean shown;
    /** Set once how long entering took, see {@link #reportEntry()}. */
    private volatile boolean entryReported;
    /** When the sandbox was complete: its player placed, every chunk of the snapshot in, the light applied. */
    private volatile long completeNanos;
    /** When the complete sandbox was put on the screen's way. */
    private volatile long revealedNanos;
    private volatile long openedNanos;

    private SandboxSession(WorldSnapshot snapshot) {
        this.remote = new RemoteSession(Minecraft.getInstance());
        this.snapshot = snapshot;
    }

    public static SandboxSession current() {
        return current;
    }

    public static boolean isActive() {
        return current != null;
    }

    /** The real session of the open sandbox, or {@code null} when none is open. */
    public static RemoteSession remote() {
        return current == null ? null : current.remote;
    }

    /** Whether an action of the real server runs with the real world in the foreground, see RemoteSession.run. */
    public static boolean inWorldScope() {
        return scope.get() != null;
    }

    /**
     * Whether the current thread is working for the real server: with its world in the foreground, or on
     * one of its packets before that, on a network thread. The innermost scope decides.
     */
    public static boolean inRemoteScope() {
        SandboxSession session = current;
        if (session == null) {
            return false;
        }
        Deque<Connection> packets = packetScope.get();
        if (!packets.isEmpty()) {
            return session.remote.owns(packets.peek());
        }
        return scope.get() != null;
    }

    /** The connection the current thread is working for, or {@code null}. */
    public static Connection sourceConnection() {
        Deque<Connection> packets = packetScope.get();
        if (!packets.isEmpty()) {
            return packets.peek();
        }
        RemoteSession owner = scope.get();
        return owner == null ? null : owner.connection();
    }

    /** Marks the current thread as working on a packet of {@code connection}, until the matching leave. */
    public static void enterPacketScope(Connection connection) {
        packetScope.get().push(connection);
    }

    public static void leavePacketScope() {
        Deque<Connection> packets = packetScope.get();
        if (!packets.isEmpty()) {
            packets.pop();
        }
        if (packets.isEmpty()) {
            packetScope.remove();
        }
    }

    static void enterRemoteScope(RemoteSession owner) {
        scope.set(owner);
    }

    static void leaveRemoteScope() {
        scope.remove();
    }

    /** The last error that kept a sandbox from opening, or the player from returning from one. */
    public static Throwable lastFailure() {
        return lastFailure;
    }

    public static void fail(Throwable failure) {
        lastFailure = failure;
    }

    static void clearFailure() {
        lastFailure = null;
    }

    /**
     * Whether a packet must be held back: it is on its way to the real server although the sandbox is what
     * the client shows, and it does not come from an action of the real server. Only code that got hold of
     * the real connection from inside the sandbox can have sent it. Every such packet is counted, see
     * {@link #outboundLeaks()}. The answers the protocol needs are another matter: the real server would
     * kick the player without them, and it asks for one every few seconds, so they are let through.
     */
    public static boolean leaksToRealServer(Connection connection, Packet<?> packet) {
        SandboxSession session = current;
        if (session == null || !session.sandboxShown || scope.get() != null || session.remote.connection() != connection
                || answersTheProtocol(packet)) {
            return false;
        }
        if (outboundLeaks.incrementAndGet() == 1) {
            firstOutboundLeak = packet.getClass().getName() + " was sent from\n" + whereFrom();
            OlelandClient.LOGGER.warn("A packet of the sandbox's side was on its way to the real connection:\n{}", firstOutboundLeak);
        }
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

    /**
     * How many packets were on their way to the real server from the sandbox's side since the last sandbox
     * was opened, the protocol's own answers left out.
     */
    public static int outboundLeaks() {
        return outboundLeaks.get();
    }

    /** The first of them as text, or {@code null}. */
    public static String firstOutboundLeak() {
        return firstOutboundLeak;
    }

    /** Where the current thread comes from, as far as the game, Fabric API and this mod are concerned. */
    private static String whereFrom() {
        StringBuilder text = new StringBuilder();
        for (StackTraceElement element : Thread.currentThread().getStackTrace()) {
            String name = element.getClassName();
            if (name.startsWith("io.github.kelemiao.oleland.") || name.startsWith("net.minecraft.")
                    || name.startsWith("net.fabricmc.")) {
                text.append("    at ").append(element).append('\n');
                if (text.length() > 1500) {
                    break;
                }
            }
        }
        return text.toString();
    }

    /**
     * Whether the real server lets the body be where it is without hearing from it. Vanilla marks a player
     * as flying who neither falls nor has anything but air around and under them, and kicks them once that
     * has lasted four seconds. The mark is made on every movement the client reports and kept while none
     * comes, so a body left in mid-air is kicked for doing no more than stand still. The sandbox is opened
     * only from a place the server takes as standing, or in one of the states vanilla exempts.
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

    /**
     * Opens the sandbox for a snapshot taken around the player. On failure the real world is left as it
     * was, {@link #isActive()} stays {@code false} and {@link #lastFailure()} says why.
     *
     * @throws IllegalArgumentException if the snapshot cannot be used here
     */
    public static void open(WorldSnapshot snapshot) {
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
        if (!snapshot.dimension().equals(mc.level.dimension())) {
            throw new IllegalArgumentException("The snapshot must be of the current dimension");
        }
        checkDimensionIsVanilla();

        SandboxSession session = new SandboxSession(snapshot);
        current = session;
        outboundLeaks.set(0);
        firstOutboundLeak = null;
        session.openedNanos = System.nanoTime();
        session.view = ViewPose.capture(mc);
        // The last picture of the real world stays on the screen until the sandbox has taken its place.
        FrameHold.begin();
        try {
            long phase = System.nanoTime();
            // Before the sandbox's world is loaded, because loading it replaces the tags of the registries
            // that the client and the sandbox share.
            SessionMetadata.capture();

            // The body stays where it is on the real server, so nothing that is in progress may continue.
            player.closeContainer();
            mc.gameMode.stopDestroyBlock();
            if (player.isUsingItem()) {
                mc.gameMode.releaseUsingItem(player);
            }
            player.setSprinting(false);
            session.remote.connection().send(new ServerboundPlayerCommandPacket(
                    player, ServerboundPlayerCommandPacket.Action.STOP_SPRINTING));
            session.remote.connection().send(new ServerboundPlayerInputPacket(Input.EMPTY));
            LocalPlayerInputAccessor input = (LocalPlayerInputAccessor) player;
            input.oleland$lastInput(Input.EMPTY);
            input.oleland$wasSprinting(false);
            if (!player.isPassenger()) {
                // What the client sends when nothing moves. It has the server look at where the body is now
                // and find it standing on something, instead of going by the body's last movement.
                session.remote.connection().send(new ServerboundMovePlayerPacket.StatusOnly(
                        player.onGround(), player.horizontalCollision));
            }
            OlelandClient.LOGGER.info("Sandbox: the real session is put on hold after {} ms",
                    millisSince(phase));

            phase = System.nanoTime();
            session.server = SandboxServer.start(snapshot, new LevelData.RespawnData(
                    GlobalPos.of(snapshot.dimension(), player.blockPosition()),
                    // The world keeps the angle of its spawn point within ±180°. Where the player looks is not.
                    Mth.wrapDegrees(player.getYRot()), Mth.clamp(player.getXRot(), -90.0F, 90.0F)));
            OlelandClient.LOGGER.info("Sandbox: the server is up after {} ms", millisSince(phase));

            // From here on nothing is shown until the sandbox can take the place of what was on the screen.
            // The real world is kept by the remote session.
            SandboxServer server = session.server;
            session.sandboxShown = true;
            mc.gameRenderer.resetData();
            // From here on the renderer keeps what it has drawn of the real world for the sandbox.
            LevelHandover.toSandbox();
            mc.setLevel(null);
            mc.player = null;
            mc.gameMode = null;
            MinecraftAccessor accessor = (MinecraftAccessor) mc;
            accessor.oleland$server(server);
            accessor.oleland$local(true);
            long deadline = System.nanoTime() + WAIT_TIMEOUT_NANOS;
            waitFor(() -> server.isReady() || server.isShutdown() || System.nanoTime() >= deadline);
            if (!server.isReady()) {
                throw new IllegalStateException("The sandbox server did not start");
            }

            // Logs into the sandbox the way singleplayer logs into its server: over a memory channel.
            SocketAddress address = server.getConnection().startMemoryChannel();
            Connection connection = Connection.connectToLocalServer(address);
            session.localConnection = connection;
            retiredConnections.add(connection);
            connection.initiateServerboundPlayConnection(address.toString(), 0,
                    new ClientHandshakePacketListenerImpl(connection, mc, null, null, true, null, message -> {
                    }, new LevelLoadTracker(), null));
            connection.send(new ServerboundHelloPacket(mc.getUser().getName(), mc.getUser().getProfileId()));
            accessor.oleland$pending(connection);
            OlelandClient.LOGGER.info("Sandbox: logging in after {} ms in all", millisSince(session.openedNanos));
        } catch (Throwable error) {
            OlelandClient.LOGGER.error("Could not open the sandbox", error);
            lastFailure = error;
            try {
                session.returnToRemote();
            } catch (RuntimeException | Error returnFailure) {
                // Nothing else can be done; the sandbox stays so that leaving it can be tried again.
                error.addSuppressed(returnFailure);
                OlelandClient.LOGGER.error("Could not put the real world back after the sandbox failed to open",
                        returnFailure);
            }
        }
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

    private static long millisSince(long fromNanos) {
        return (System.nanoTime() - fromNanos) / 1_000_000L;
    }

    private static long millisBetween(long fromNanos, long toNanos) {
        return (toNanos - fromNanos) / 1_000_000L;
    }

    /** When this sandbox was asked for. */
    public long openedNanos() {
        return openedNanos;
    }

    /**
     * How long after the sandbox was asked for its world was complete, in milliseconds, or {@code -1}
     * while it is not yet; for the self-test.
     */
    public long completeAfterMillis() {
        return completeNanos == 0 ? -1L : (completeNanos - openedNanos) / 1_000_000L;
    }

    /**
     * How long after the sandbox was complete it was put on the screen's way, in milliseconds, or
     * {@code -1} until then; for the self-test.
     */
    public long revealedAfterCompleteMillis() {
        return revealedNanos == 0 || completeNanos == 0 ? -1L : (revealedNanos - completeNanos) / 1_000_000L;
    }

    /**
     * Whether the sandbox is on the screen. Until it is, the last picture of the real world stays there,
     * see {@link FrameHold}.
     */
    public boolean isShown() {
        return shown;
    }

    /** What the player saw when the picture was kept; {@code null} once the sandbox is left. */
    ViewPose view() {
        return view;
    }

    /** Whether the sandbox goes on from the camera of the picture that was on the screen, and not from where the player had got to by then. */
    public boolean goesOnFromPicture() {
        return view != null && view.ofPicture();
    }

    /** The pose the sandbox goes on from, as text; for the self-test. */
    public String describeView() {
        return String.valueOf(view);
    }

    /** The sandbox's server has said where its player is. Called from the client thread. */
    public void placed() {
        if (!placed) {
            OlelandClient.LOGGER.info("Sandbox: the server has placed the player after {} ms", millisSince(openedNanos));
        }
        placed = true;
    }

    /** How often light is applied in one go before it is left to the ticks, see lightApplied. */
    private static final int MOST_LIGHT_ROUNDS = 10_000;

    /**
     * Puts the sandbox on the screen once it can take the place of the picture that is kept: its server
     * has placed the player and every chunk of the snapshot has arrived. The picture is let go with the
     * next frame that is drawn in full, see {@link FrameHold#awaitView()}. Call once per client tick
     * until it answers {@code true}.
     */
    boolean reveal(Minecraft mc) {
        if (shown || !sandboxShown || !placed || mc.level == null || mc.player == null) {
            return false;
        }
        if (!worldReady(mc)) {
            return false;
        }
        if (completeNanos == 0) {
            completeNanos = System.nanoTime();
        }
        ViewPose pose = view;
        if (pose != null) {
            // Where the picture was taken from, so that the sandbox goes on from what was seen.
            pose.apply(mc, mc.player);
        }
        if (mc.screen instanceof LevelLoadingScreen) {
            mc.setScreen(null);
        }
        shown = true;
        LevelHandover.sandboxShown(mc.levelRenderer);
        FrameHold.awaitView();
        revealedNanos = System.nanoTime();
        OlelandClient.LOGGER.info("Sandbox: complete and on the screen's way after {} ms; the picture of the real world is kept until a frame of the sandbox is drawn in full",
                millisSince(openedNanos));
        return true;
    }

    private boolean worldReady(Minecraft mc) {
        // Nothing is in view before the first frame of the sandbox was drawn, and that frame is what
        // makes the renderer start on the chunks. What the renderer kept of the real world is the picture,
        // so nothing has to be compiled again for it; only the chunks have to be there.
        if (mc.levelRenderer.getVisibleSections().isEmpty()) {
            return false;
        }
        for (int chunkX = snapshot.minChunkX(); chunkX <= snapshot.maxChunkX(); chunkX++) {
            for (int chunkZ = snapshot.minChunkZ(); chunkZ <= snapshot.maxChunkZ(); chunkZ++) {
                if (snapshot.chunk(chunkX, chunkZ) != null
                        && mc.level.getChunkSource().getChunk(chunkX, chunkZ, ChunkStatus.FULL, false) == null) {
                    return false;
                }
            }
        }
        return lightApplied(mc.level);
    }

    /**
     * Applies what arrived for a world in the way of light, all of it and now. Vanilla applies a little
     * of it per frame. For the sandbox's chunks that is once, before it is on the screen: a section that
     * is marked on account of it afterwards counts as changed in the sandbox, and would be drawn again on
     * the way back. For the real world it is on the way back, before the picture is let go.
     *
     * @return whether nothing of it is left
     */
    static boolean lightApplied(ClientLevel level) {
        Deque<Runnable> updates = ((ClientLevelAccessor) level).oleland$lightUpdates();
        LevelLightEngine light = level.getChunkSource().getLightEngine();
        for (int rounds = 0; !updates.isEmpty() || light.hasLightWork(); rounds++) {
            if (rounds >= MOST_LIGHT_ROUNDS) {
                OlelandClient.LOGGER.warn("The light that arrived for a world is not all applied after {} rounds", rounds);
                return true;
            }
            level.pollLightUpdates();
            light.runLightUpdates();
        }
        return true;
    }

    public SandboxServer server() {
        return server;
    }

    /** The snapshot the sandbox was made from. */
    public WorldSnapshot snapshot() {
        return snapshot;
    }

    /** Whether the snapshot has the chunk with these coordinates, so that the sandbox has the real world's blocks there. */
    public boolean snapshotCovers(int chunkX, int chunkZ) {
        return snapshot.chunk(chunkX, chunkZ) != null;
    }

    /** The level of the sandbox server, or {@code null} while it is starting. */
    public ServerLevel level() {
        return server == null ? null : server.sandboxLevel();
    }

    public boolean isReturning() {
        return returning;
    }

    /**
     * Drives the real connection while the sandbox is open, and sees to the servers of sandboxes that
     * were left and stop in the background. Call once per client tick.
     */
    public static void tick() {
        SandboxSession session = current;
        if (session != null) {
            if (!session.returning) {
                session.remote.tick();
            }
            session.reportEntry();
            session.stayWithThePicture();
        }
        finishStopping();
    }

    /**
     * The sandbox is on the screen's way and the picture is still kept. The ticks go on behind the
     * picture, and the frame that lets it go has to be drawn from where the picture was taken: so the
     * player is put back there at the end of every tick for as long as the picture is kept. A player who
     * is in the air on the picture would come down in those ticks, and stand lower once it is let go.
     */
    private void stayWithThePicture() {
        Minecraft mc = Minecraft.getInstance();
        if (shown && view != null && FrameHold.holding() && mc.player != null) {
            view.apply(mc, mc.player);
            mc.player.setDeltaMovement(Vec3.ZERO);
        }
    }

    /** Says once how long entering took, in the first tick in which the picture is no longer kept. */
    private void reportEntry() {
        if (shown && !entryReported && !FrameHold.holding()) {
            entryReported = true;
            OlelandClient.LOGGER.info("Sandbox opened in {} ms: {} chunks within {} chunks of the player, {} not received; "
                    + "the picture was kept for the last {} ms", millisSince(openedNanos), snapshot.chunkCount(),
                    snapshot.radiusChunks(), snapshot.missingChunkCount(), FrameHold.heldMillis());
        }
    }

    /** A sandbox whose player left it while its server was still stopping. */
    private static final class Stopping {
        final SandboxServer server;
        /** When leaving it was asked for. */
        final long leftNanos;
        /** Whether the player was told that this server takes long. */
        boolean warned;
        /** Whether it was said how long the picture was kept when leaving. */
        boolean reported;

        Stopping(SandboxServer server, long leftNanos) {
            this.server = server;
            this.leftNanos = leftNanos;
        }
    }

    /** The servers of sandboxes that were left, in the order of leaving. Used on the client thread only. */
    private static final Deque<Stopping> stopping = new ArrayDeque<>();
    /** How long a server that was told to stop may take to have its thread ended before it is said. */
    private static final long STOPPING_WARN_NANOS = 10_000_000_000L;

    /** Says and removes what is left of the sandboxes whose servers have ended by now. */
    private static void finishStopping() {
        Iterator<Stopping> left = stopping.iterator();
        while (left.hasNext()) {
            Stopping stoppingServer = left.next();
            long since = System.nanoTime() - stoppingServer.leftNanos;
            if (!stoppingServer.reported && !FrameHold.holding()) {
                stoppingServer.reported = true;
                OlelandClient.LOGGER.info("Sandbox closed: the picture of the sandbox was kept for {} ms when leaving",
                        FrameHold.heldMillis());
            }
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

    static void tickRemote() {
        SandboxSession session = current;
        if (session != null) {
            session.remote.tick();
        }
    }

    /**
     * Blocks the client thread until {@code done} holds or the game is being closed. Meanwhile packets
     * are handled and queued work is done, as in the loop vanilla uses while a world loads; the window
     * keeps being drawn without the world, and the real connection is served. Game time stands still.
     *
     * <p>To be called on the client thread, and only from a place where a client tick must not start
     * over: the game's own tasks are run here, and a tick would otherwise be started again from inside.
     */
    static void waitFor(BooleanSupplier done) {
        Minecraft mc = Minecraft.getInstance();
        MinecraftAccessor accessor = (MinecraftAccessor) mc;
        FrameHold.withoutTheWorld(true);
        try {
            while (!done.getAsBoolean() && mc.isRunning()) {
                tickRemote();
                mc.packetProcessor().processQueuedPackets();
                while (mc.pollTask()) {
                }
                accessor.oleland$runFrame(false);
            }
        } finally {
            FrameHold.withoutTheWorld(false);
        }
    }

    public static boolean retired(Connection connection) {
        return retiredConnections.contains(connection);
    }

    public static void rememberListener(Connection connection, PacketListener listener) {
        listenerOwners.put(listener, new WeakReference<>(connection));
    }

    /**
     * Runs an action the real server caused with the real session in the foreground, when the sandbox is
     * open; otherwise runs it as it is. Late callbacks of retired connections are dropped.
     */
    public static void runFor(Connection connection, Runnable action) {
        SandboxSession session = current;
        if (retired(connection) && !(session != null && session.localConnection == connection && !session.returning)) {
            return;
        }
        if (session != null && session.remote.owns(connection)) {
            if (session.remote.active(connection)) {
                session.remote.run(action);
            }
        } else {
            action.run();
        }
    }

    /** The same for a listener, which is how packet handling is dispatched. */
    public static void runFor(PacketListener listener, Runnable action) {
        SandboxSession session = current;
        WeakReference<Connection> reference = listenerOwners.get(listener);
        Connection owner = reference == null ? null : reference.get();
        if (owner != null && retired(owner) && !(session != null && session.localConnection == owner && !session.returning)) {
            return;
        }
        if (session != null && session.remote.owns(listener)) {
            if (session.remote.accepts(listener)) {
                session.remote.run(action);
            }
        } else {
            action.run();
        }
    }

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

    /** Whether the connection to the sandbox is this session's. */
    public boolean ownsLocal(Connection connection) {
        return connection == localConnection;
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

    /** The game is closing: stop the sandbox without showing anything. */
    public static void shutdown() {
        FrameHold.end();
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
        boolean clean = attempt(() -> {
            if (session.localConnection != null) {
                session.localConnection.disconnect(Component.literal("Client closing"));
            }
            if (server != null) {
                server.halt(true);
            }
        }, "stop the sandbox while the game closes");
        MinecraftAccessor accessor = (MinecraftAccessor) Minecraft.getInstance();
        accessor.oleland$server(null);
        accessor.oleland$pending(null);
        accessor.oleland$local(false);
        session.sandboxShown = false;
        clean &= attempt(session.remote::restoreForShutdown, "put the real world back while the game closes");
        SessionMetadata.clear();
        if (session.remote.connected()) {
            session.remote.connection().disconnect(Component.literal("Client closing"));
        }
        current = null;
        LevelHandover.done();
        if (server != null && server.isShutdown()) {
            clean &= attempt(() -> SandboxServer.deleteDirectory(server.directory()), "remove the sandbox world while the game closes");
        }
        if (!clean) {
            OlelandClient.LOGGER.error("The sandbox was not closed cleanly; a world may be left in {}", SandboxServer.root());
        }
    }

    /** How long the sandbox's server is given to leave its tick loop before the real world is put back regardless. */
    private static final long TICK_OUT_NANOS = 500_000_000L;

    /**
     * Leaves the sandbox and shows the real world again. The sandbox's server stops in the background:
     * it is waited for to stop ticking, not to finish stopping, and its world is removed once it has,
     * see {@link #finishStopping()}.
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
        // From here on the picture of the sandbox stays on the screen until the real world can take its place.
        FrameHold.begin();
        long exitStarted = System.nanoTime();
        long realWorldReady = exitStarted;
        long tickedOut = exitStarted;
        long tagsBack = exitStarted;
        long addonsBack = exitStarted;
        long worldBack = exitStarted;
        SandboxServer server = this.server;
        boolean clean = true;
        boolean realWorldComing = false;
        try {
            waitUntilRealWorldIsReady();
            realWorldReady = System.nanoTime();
            if (server != null) {
                // Once its thread has left its tick loop, the sandbox's server touches no registry, and
                // the real server's tags can go back while it goes on stopping in the background. Its
                // world is removed once it has, whatever comes of the rest.
                stopping.add(new Stopping(server, exitStarted));
                server.stopTicking();
                long deadline = System.nanoTime() + TICK_OUT_NANOS;
                waitFor(() -> server.isStopped() || System.nanoTime() >= deadline);
            }
            tickedOut = System.nanoTime();

            returning = true;
            try {
                if (localConnection != null) {
                    localConnection.disconnect(Component.literal("Leaving the sandbox"));
                    if (localConnection.getPacketListener() instanceof ClientPacketListener play) {
                        play.close();
                    }
                }
                MinecraftAccessor accessor = (MinecraftAccessor) mc;
                accessor.oleland$server(null);
                accessor.oleland$local(false);
                accessor.oleland$pending(null);
                mc.gameRenderer.resetData();
                // The renderer keeps what it has drawn of the sandbox until the real world takes its place.
                LevelHandover.toReal();
                mc.setLevel(null);
                mc.player = null;
                mc.gameMode = null;
                // With no world on screen nothing looks at the registries while they change.
                sandboxShown = false;
                clean &= attempt(SessionMetadata::restore, "put the tags of the real server back");
                tagsBack = System.nanoTime();
                clean &= attempt(FabricNetworking::restore, "give the network addons of Fabric API back to the real server");
                addonsBack = System.nanoTime();
                // The real player has not moved since the sandbox was entered, and is not to start behind
                // the picture that is kept: what speed they had then would carry them on.
                LocalPlayer real = remote.player();
                if (real != null) {
                    real.setDeltaMovement(0.0, real.getDeltaMovement().y, 0.0);
                }
                if (remote.connected()) {
                    remote.restore();
                } else {
                    remote.restoreForShutdown();
                }
                worldBack = System.nanoTime();
            } catch (RuntimeException | Error failure) {
                lastFailure = failure;
                throw new IllegalStateException("Could not leave the sandbox", failure);
            } finally {
                current = null;
                SessionMetadata.clear();
                LevelHandover.done();
            }
            // The real world is set up; the picture is let go with the next frame of it that is drawn in full.
            FrameHold.awaitView();
            realWorldComing = true;
            OlelandClient.LOGGER.info("Sandbox left after {} ms in all: waiting for the real server {}, the sandbox's server leaving its loop {}, "
                    + "the real server's tags {}, its network addons {}, its world {}",
                    millisBetween(exitStarted, System.nanoTime()), millisBetween(exitStarted, realWorldReady),
                    millisBetween(realWorldReady, tickedOut), millisBetween(tickedOut, tagsBack),
                    millisBetween(tagsBack, addonsBack), millisBetween(addonsBack, worldBack));
        } finally {
            if (!realWorldComing) {
                // The sandbox stays as it is: there is nothing to wait for.
                FrameHold.end();
            }
        }

        // Taken before anything else is taken apart: the real server may be gone already.
        PacketListener realListener = remote.connection().getPacketListener();
        if (!remote.connected()) {
            // The real server is gone; show why, as vanilla would after a disconnect.
            mc.disconnect(remote.disconnectScreen(), false, false);
            FrameHold.end();
        } else if (localFailure != null) {
            notifyLocal(Component.translatable("oleland.message.local_connection_lost", localFailure.reason()));
        }
        if (!clean) {
            // The world is back, but the server's data may not be as the server knows it. Joining again puts it right.
            notifyLocal(Component.translatable("oleland.message.server_data_not_restored"));
        }
        followTransfer(mc, realListener);
    }

    /** Carries out the transfer the real server asked for while it was in the background. */
    private void followTransfer(Minecraft mc, PacketListener realListener) {
        ClientboundTransferPacket transfer = remote.takeTransfer();
        if (transfer != null && realListener instanceof ClientCommonPacketListenerImpl listener) {
            // Outside the tick in which the sandbox was left.
            mc.execute(() -> listener.handleTransfer(transfer));
        }
    }

    /**
     * Waits until the real world can be shown again. When the real server has not finished sending it,
     * the sandbox stays and the player can try again.
     */
    private void waitUntilRealWorldIsReady() {
        if (!remote.connected() || remote.foregroundReady()) {
            return;
        }
        notifyLocal(Component.translatable("oleland.message.waiting_for_server"));
        long deadline = System.nanoTime() + WAIT_TIMEOUT_NANOS;
        waitFor(() -> !remote.connected() || remote.foregroundReady() || System.nanoTime() >= deadline);
        if (remote.connected() && !remote.foregroundReady()) {
            throw new IllegalStateException("The real server is still loading; the sandbox is kept");
        }
    }

    /** Tells the player something, in the sandbox or in the real world, whichever is shown. */
    public static void notifyLocal(Component message) {
        Minecraft mc = Minecraft.getInstance();
        scheduleLocal(() -> {
            if (mc.player != null) {
                mc.player.displayClientMessage(message, false);
            } else {
                OlelandClient.LOGGER.info("{}", message.getString());
            }
        });
    }

    /** The real server disconnected while it was in the background. */
    static void notifyRemoteDisconnected(DisconnectionDetails details) {
        notifyLocal(Component.translatable("oleland.message.remote_disconnected", details.reason()));
    }

    /** Queues a task for the client thread that runs without the real session in the foreground. */
    public static void scheduleLocal(Runnable task) {
        RemoteSession previous = scope.get();
        scope.remove();
        try {
            Minecraft.getInstance().schedule(task);
        } finally {
            if (previous != null) {
                scope.set(previous);
            }
        }
    }

    /**
     * The real server wants to show a screen. While the sandbox is shown, the screen is kept and shown
     * on return instead.
     */
    public static void queueRemoteScreen(Screen screen) {
        RemoteSession remote = remote();
        if (screen == null || screen.getClass().getName().contains("ReceivingLevel")) {
            // The real world was replaced and is on its way; showing its loading screen later would only
            // hide the world.
            if (remote != null) {
                remote.recordScreen(null);
            }
            return;
        }
        String name = screen.getClass().getName();
        if (name.contains("LevelLoading") || name.contains("ServerReconfig")) {
            return;
        }
        if (remote != null) {
            remote.recordScreen(screen);
        }
        notifyLocal(Component.translatable("oleland.message.remote_screen", screen.getTitle()));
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
}
