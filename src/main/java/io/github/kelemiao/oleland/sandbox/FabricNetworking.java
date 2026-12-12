package io.github.kelemiao.oleland.sandbox;

import net.fabricmc.fabric.impl.networking.client.ClientConfigurationNetworkAddon;
import net.fabricmc.fabric.impl.networking.client.ClientNetworkingImpl;
import net.fabricmc.fabric.impl.networking.client.ClientPlayNetworkAddon;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.Connection;

import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Fabric API keeps, for the whole client, the network addon of the connection that joined last, in
 * {@code ClientNetworkingImpl}. While the sandbox is open that is the sandbox's connection.
 *
 * <p>So that mods' networking still works for the real server: while the current thread works for the
 * real server it gets the real server's addons instead, and the sandbox joining or leaving does not clear
 * them. When the player is back in the real world, its addon is the client's again.
 *
 * <p>Derived from Simulatica's {@code WorkshopFabricNetworkingMixin} and its companions (MIT, Copyright
 * (c) 2026 Ryan100C). What is left out is a transfer to another server in the background: this mod follows
 * a transfer when the player leaves the sandbox.
 */
public final class FabricNetworking {
    /** The real server's addons, by connection, for as long as a sandbox's addon is the client's "current" one. */
    private static final Map<Connection, ClientPlayNetworkAddon> playAddons =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<Connection, ClientConfigurationNetworkAddon> configurationAddons =
            Collections.synchronizedMap(new WeakHashMap<>());
    /** Fabric API's setters read and write a static field, and a network thread may call them. */
    private static final Object setters = new Object();

    private FabricNetworking() {
    }

    /**
     * The connection to act for, when the current thread works for the real server; else {@code null},
     * and Fabric API is left to itself.
     */
    public static Connection owner() {
        return SandboxSession.inRemoteScope() && SandboxSession.remote() != null ? SandboxSession.sourceConnection() : null;
    }

    public static ClientPlayNetworkAddon playAddon(Connection owner) {
        return playAddons.get(owner);
    }

    public static void playAddon(Connection owner, ClientPlayNetworkAddon addon) {
        if (addon == null) {
            playAddons.remove(owner);
        } else {
            playAddons.put(owner, addon);
        }
    }

    public static ClientConfigurationNetworkAddon configurationAddon(Connection owner) {
        return configurationAddons.get(owner);
    }

    public static void configurationAddon(Connection owner, ClientConfigurationNetworkAddon addon) {
        if (addon == null) {
            configurationAddons.remove(owner);
        } else {
            configurationAddons.put(owner, addon);
        }
    }

    /** What Fabric API's setters are synchronized on. */
    public static Object setters() {
        return setters;
    }

    /** A connection is gone, so its addons are not needed any more. */
    public static void forget(Connection connection) {
        playAddons.remove(connection);
        configurationAddons.remove(connection);
    }

    /**
     * Makes the real server's addon the client's again. Call before the real world is shown and while the
     * session still exists.
     */
    public static void restore() {
        // A configuration that did not come to an end may have left its addon behind.
        ClientNetworkingImpl.setClientConfigurationAddon(null);
        RemoteSession remote = SandboxSession.remote();
        if (remote == null) {
            return;
        }
        Connection connection = remote.connection();
        boolean playing = remote.connected() && connection.isConnected()
                && connection.getPacketListener() instanceof ClientPacketListener play;
        ClientNetworkingImpl.setClientPlayAddon(playing
                ? ClientNetworkingImpl.getAddon((ClientPacketListener) connection.getPacketListener()) : null);
    }
}
