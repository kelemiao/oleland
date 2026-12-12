package io.github.kelemiao.oleland.sandbox;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.Connection;
import net.minecraft.network.DisconnectionDetails;
import net.minecraft.network.PacketListener;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.ClientboundTransferPacket;
import net.minecraft.network.protocol.game.ServerboundClientTickEndPacket;
import net.minecraft.world.entity.Entity;

import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The connection to the real server, together with its world, player and game mode, kept alive while the
 * sandbox is what the client shows.
 *
 * <p>While the sandbox is open, packets of the real server still arrive. They are handled by vanilla code
 * that reads {@code Minecraft.level} and {@code Minecraft.player}, which then point at the sandbox. So
 * every such action runs inside {@link #run}, which swaps in the real objects for its duration. Derived
 * from Simulatica's {@code RemoteSession} (MIT, Copyright (c) 2026 Ryan100C).
 */
public final class RemoteSession {
    /** How often the real connection is driven while the sandbox is shown. Vanilla does it every frame. */
    private static final long TICK_INTERVAL_NANOS = 50_000_000L;

    private volatile Connection connection;
    private final Set<Connection> connections = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private final Map<PacketListener, Connection> listeners = new ConcurrentHashMap<>();
    private volatile DisconnectionDetails disconnected;
    private volatile Screen disconnectScreen;
    private Screen pendingScreen;
    /** The transfer the real server asked for while it was in the background, see deferTransfer. */
    private volatile ClientboundTransferPacket transfer;
    private long nextTick;

    private ClientLevel level;
    private LocalPlayer player;
    private MultiPlayerGameMode gameMode;
    private Entity camera;
    private final ClientLevel initialLevel;
    private final LocalPlayer initialPlayer;
    private final MultiPlayerGameMode initialGameMode;

    RemoteSession(Minecraft mc) {
        level = mc.level;
        player = mc.player;
        gameMode = mc.gameMode;
        camera = mc.getCameraEntity();
        initialLevel = level;
        initialPlayer = player;
        initialGameMode = gameMode;
        connection = Objects.requireNonNull(mc.getConnection(), "a connection is required").getConnection();
        connections.add(connection);
        listeners.put(mc.getConnection(), connection);
        SandboxSession.rememberListener(connection, mc.getConnection());
    }

    public Connection connection() {
        return connection;
    }

    /** The listener that speaks with the real server in play, or {@code null} while there is none. */
    public ClientPacketListener playListener() {
        return connection != null && connection.getPacketListener() instanceof ClientPacketListener play ? play : null;
    }

    public LocalPlayer player() {
        return player;
    }

    public ClientLevel level() {
        return level;
    }

    public boolean owns(Connection value) {
        return connections.contains(value);
    }

    public boolean owns(PacketListener value) {
        return listeners.containsKey(value);
    }

    /** Whether the listener is the current play listener of the real connection. */
    public boolean accepts(PacketListener value) {
        return listeners.get(value) == connection && value == connection.getPacketListener();
    }

    public boolean active(Connection value) {
        return value == connection;
    }

    /** Whether the real server has disconnected since the sandbox was opened. */
    public boolean connected() {
        return disconnected == null;
    }

    /** Whether the real world can be shown again as it was. */
    public boolean foregroundReady() {
        return connection.isConnected() && player != null && level != null
                && connection.getPacketListener() instanceof ClientPacketListener play && play.hasClientLoaded();
    }

    public Screen disconnectScreen() {
        return disconnectScreen;
    }

    /** A screen the real server showed while it was in the background; shown again on return. */
    public void recordScreen(Screen screen) {
        pendingScreen = screen;
    }

    public void listenerChanged(Connection source, PacketListener listener) {
        if (owns(source)) {
            listeners.put(listener, source);
        }
    }

    /** The real server replaced its world, for example after a respawn or a dimension change. */
    public void setLevel(ClientLevel value) {
        level = value;
    }

    public void clearLevel() {
        level = null;
        player = null;
        gameMode = null;
        camera = null;
    }

    public void setCamera(Entity value) {
        camera = value;
    }

    /**
     * Runs an action of the real server with the client's world, player and game mode pointing at the
     * real ones, and restores the sandbox's afterwards. Changes the action made to them are kept.
     */
    public void run(Runnable action) {
        Minecraft mc = Minecraft.getInstance();
        if (!mc.isSameThread()) {
            mc.execute(() -> run(action));
            return;
        }
        if (SandboxSession.inWorldScope()) {
            action.run();
            return;
        }

        ClientLevel sandboxLevel = mc.level;
        LocalPlayer sandboxPlayer = mc.player;
        MultiPlayerGameMode sandboxMode = mc.gameMode;
        SandboxSession.enterRemoteScope(this);
        mc.level = level;
        mc.player = player;
        mc.gameMode = gameMode;
        try {
            action.run();
        } finally {
            level = mc.level;
            player = mc.player;
            gameMode = mc.gameMode;
            mc.level = sandboxLevel;
            mc.player = sandboxPlayer;
            mc.gameMode = sandboxMode;
            SandboxSession.leaveRemoteScope();
        }
    }

    /** Shows the real world again. */
    void restore() {
        Minecraft mc = Minecraft.getInstance();
        mc.player = player;
        mc.gameMode = gameMode;
        mc.setLevel(level);
        mc.setCameraEntity(camera != null ? camera : player);
        mc.setScreen(disconnectScreen != null ? disconnectScreen : pendingScreen);
    }

    /** Puts the world the sandbox was opened in back, when the game is closing and nothing else matters. */
    void restoreForShutdown() {
        Minecraft mc = Minecraft.getInstance();
        mc.player = initialPlayer;
        mc.gameMode = initialGameMode;
        mc.setLevel(initialLevel);
        mc.setCameraEntity(initialPlayer);
    }

    /**
     * Keeps the real connection going: processes what it received, answers keep-alives and tells the
     * server that a client tick has passed. Without this the real server kicks the player.
     */
    void tick() {
        long now = System.nanoTime();
        if (now < nextTick) {
            return;
        }
        nextTick = now + TICK_INTERVAL_NANOS;
        run(() -> {
            connection.tick();
            if (player != null && connection.getPacketListener() instanceof ClientPacketListener play && play.hasClientLoaded()) {
                play.send(ServerboundClientTickEndPacket.INSTANCE);
            }
        });
    }

    /** Records that the real server disconnected. The player is told when they return to it. */
    public void disconnect(Connection source, DisconnectionDetails details, Screen screen) {
        Minecraft mc = Minecraft.getInstance();
        if (!mc.isSameThread()) {
            mc.execute(() -> disconnect(source, details, screen));
            return;
        }
        if (SandboxSession.remote() != this || source != connection) {
            return;
        }
        disconnected = details;
        disconnectScreen = screen;
        SandboxSession.notifyRemoteDisconnected(details);
    }

    /**
     * The real server wants the player on another server. Vanilla follows at once, which here would
     * replace the connection the real world belongs to. It is followed when the player leaves the sandbox.
     */
    public void deferTransfer(ClientboundTransferPacket packet) {
        Minecraft mc = Minecraft.getInstance();
        if (!mc.isSameThread()) {
            mc.execute(() -> deferTransfer(packet));
            return;
        }
        if (SandboxSession.remote() != this || transfer != null) {
            return;
        }
        transfer = packet;
        SandboxSession.notifyLocal(Component.translatable("oleland.message.transfer_deferred"));
    }

    /** Hands over the transfer that was asked for, if any. */
    public ClientboundTransferPacket takeTransfer() {
        ClientboundTransferPacket packet = transfer;
        transfer = null;
        return packet;
    }
}
